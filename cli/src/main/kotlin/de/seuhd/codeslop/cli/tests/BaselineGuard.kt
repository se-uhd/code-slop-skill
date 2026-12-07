package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitObjects
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendor.Vendor
import java.nio.file.Files
import java.nio.file.Path

/**
 * `change-weakens-test` for the baseline of the worktree [root] in the hooks (ADR 012): a count above an earlier
 * [State], a new entry, or a baseline at another path, by the comparison of `scan-tests --check-baseline-against`.
 * [Loosening] adds a configuration that checks less. [config] is the configuration that the hook reads, and the
 * baseline of the working tree is at the path of its own configuration. A state before the adoption of code-slop has
 * no baseline that a change can raise.
 */
class BaselineGuard(
    private val root: Path,
    private val config: Config
) {
    /**
     * A baseline at one point: the [commit] that renames count from, its [path], and its [text], null without one.
     * [adopted] tells whether code-slop was set up there, by a baseline, a configuration file, or a vendored manifest.
     */
    data class State(
        val commit: String?,
        val path: String,
        val text: String?,
        val adopted: Boolean = true
    )

    /** The baseline of the commit [revision] at the path of its configuration, or null when it does not resolve. */
    fun at(revision: String): State? {
        val commit = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}") ?: return null
        val path = runCatching { Renames.baselinePathAt(root, commit) }.getOrDefault(Baseline.DEFAULT_PATH)
        val text = Git.run(root, "show", "$commit:$path")
        return State(commit, path, text, text != null || setUp(root, commit))
    }

    /**
     * The baseline of the working tree at the path that the configuration of the working tree names, which a commit
     * would take, or at the path of [config] when the hook cannot read that configuration.
     */
    fun working(): State {
        val path = workingPath()
        val text =
            runCatching { RepositoryPaths.resolve(root, path, "[tests] baseline") }
                .getOrNull()
                ?.takeIf { Files.isRegularFile(it) }
                ?.let(Files::readString)
        val adopted = text != null || SETUP.any { Files.isRegularFile(root.resolve(it)) }
        return State(Git.run(root, "rev-parse", "-q", "--verify", "HEAD"), path, text, adopted)
    }

    private fun workingPath(): String =
        runCatching { Baseline.path(Config.load(root)) }.getOrElse { Baseline.path(config) }

    /**
     * Whether [paths], relative to the root, name the baseline of [base] or of the working tree, or a configuration
     * file.
     */
    fun concerns(
        paths: List<String>,
        base: State?
    ): Boolean {
        val names = setOfNotNull(base?.path, workingPath()) + Config.FILE_NAMES
        return paths.any { it in names }
    }

    /**
     * What the working tree lets the baseline allow beyond [base], which [label] names, such as `HEAD`. The notes say
     * how to restore the baseline and how to fix each error or allow it in the comment form of the repository.
     * Without [base], as in a repository without a commit, nothing came before. A base before the adoption passes.
     */
    fun check(
        base: State?,
        label: String
    ): CheckResult {
        // ADR-012 the commit that adopts code-slop adds its first baseline, and at its parent no check of code-slop ran
        if (base?.adopted == false) return CheckResult()
        val current = working()
        val before = base ?: State(null, current.path, null)
        val renames = before.commit?.let { Renames.since(root, it) }.orEmpty()
        val raises = Baseline.parse(current.text.orEmpty()).raisesOver(Baseline.parse(before.text.orEmpty()), renames)
        // ADR-012 a deleted baseline allows nothing, which only makes the scan stricter, so it passes
        val violations =
            listOfNotNull(
                Violation(before.path, null, "[$RULE] The change moves the baseline to ${current.path}.")
                    .takeIf { current.path != before.path }
            ) +
                raises.map { raise ->
                    Violation(
                        current.path,
                        null,
                        "[$RULE] The baseline allows ${raise.count} of ${raise.key.rule} in ${raise.key.path}, " +
                            "${raise.count - raise.allowed} more than at $label${base?.let(::had).orEmpty()}."
                    )
                }
        val loosened = Loosening.violations(root, before.commit, label)
        val restore = loosened.firstOrNull { Loosening.AGAINST in it.message }?.path
        val notes =
            (if (violations.isEmpty()) emptyList() else advice(before, current, label, raises)) +
                listOfNotNull(restore?.let { loosening(before, label, it) })
        return CheckResult(violations = violations + loosened, notes = notes)
    }

    private fun had(before: State): String =
        if (before.text == null) ", which set up code-slop without a baseline at ${before.path}" else ""

    private fun loosening(
        before: State,
        label: String,
        path: String
    ): String {
        val committed = before.commit?.takeIf { Git.run(root, "cat-file", "-e", "$it:$path") != null }
        val command = committed?.let { ", such as with git checkout ${it.take(SHORT)} -- $path" }.orEmpty()
        return "The configuration of the test scanner only gets stricter in a change, and CI fails on such a " +
            "change as well. Restore $path as it was at $label$command, or ask the user to decide on the change."
    }

    private fun advice(
        before: State,
        current: State,
        label: String,
        raises: List<Baseline.Raise>
    ): List<String> {
        val command = before.commit?.let { ", such as with git checkout ${it.take(SHORT)} -- ${before.path}" }.orEmpty()
        val path = if (current.path == before.path) "" else ", and set [tests] baseline back to ${before.path}"
        val errors = raises.map { ScanFinding(it.key.path, 0, it.key.rule, Severity.ERROR, "") }
        val restore =
            if (before.text == null) {
                "At $label, the scan allowed no error, since it had no baseline. Delete ${current.path}$path, then " +
                    "fix each new error of the tests."
            } else {
                "Restore ${before.path} as it was at $label$command$path, then fix each new error of the tests."
            }
        return listOf(
            "The baseline only falls: The command scan-tests --update-baseline lowers a count and never raises it, " +
                "and CI fails on a baseline that allows more than the base of the change. $restore"
        ) + ExemptionExample(config).lines(root, errors)
    }

    companion object {
        const val RULE = "change-weakens-test"
        private const val SHORT = 12
        private val SETUP = Config.FILE_NAMES + Vendor.MANIFEST

        /** Whether the [commit] of [root] has a configuration file of code-slop or a manifest of vendored copies. */
        fun setUp(
            root: Path,
            commit: String
        ): Boolean = GitObjects.named(root, SETUP.map { "$commit:$it" }).values.any { it != null }
    }
}
