package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * A2 for the baseline of the worktree [root] in the hooks (ADR 012): a count above an earlier [State], a new entry, or
 * a baseline at another path, by the comparison of `scan-tests --check-baseline-against`. [Loosening] adds a
 * configuration that checks less. [config] is the configuration that the hook reads, and the baseline of the working
 * tree is at the path of its own configuration.
 */
class BaselineGuard(
    private val root: Path,
    private val config: Config
) {
    /** A baseline at one point: the [commit] that renames count from, its [path], and its [text], null without one. */
    data class State(
        val commit: String?,
        val path: String,
        val text: String?
    )

    /** The baseline of the commit [revision] at the path of its configuration, or null when it does not resolve. */
    fun at(revision: String): State? {
        val commit = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}") ?: return null
        val path = runCatching { Renames.baselinePathAt(root, commit) }.getOrDefault(Baseline.DEFAULT_PATH)
        return State(commit, path, Git.run(root, "show", "$commit:$path"))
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
        return State(Git.run(root, "rev-parse", "-q", "--verify", "HEAD"), path, text)
    }

    private fun workingPath(): String =
        runCatching { Config.load(root).string("tests.baseline") ?: Baseline.DEFAULT_PATH }
            .getOrElse { config.string("tests.baseline") ?: Baseline.DEFAULT_PATH }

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
     * Without [base], as in a repository without a commit, nothing came before.
     */
    fun check(
        base: State?,
        label: String
    ): CheckResult {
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
                            "${raise.count - raise.allowed} more than at $label."
                    )
                }
        val loosened = Loosening.violations(root, before.commit, label)
        val restore = loosened.firstOrNull { Loosening.AGAINST in it.message }?.path
        val notes =
            (if (violations.isEmpty()) emptyList() else advice(before, current, label, raises)) +
                listOfNotNull(restore?.let { loosening(before, label, it) })
        return CheckResult(violations = violations + loosened, notes = notes)
    }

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
        return listOf(
            "The baseline only falls: The command scan-tests --update-baseline lowers a count and never raises it, " +
                "and CI fails on a baseline that allows more than the base of the change. Restore ${before.path} " +
                "as it was at $label$command$path, then fix each new error of the tests."
        ) + ExemptionExample(config).lines(errors)
    }

    companion object {
        const val RULE = "A2"
        private const val SHORT = 12
    }
}
