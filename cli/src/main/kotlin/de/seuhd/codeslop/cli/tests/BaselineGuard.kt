package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendored.VendoredTexts
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the baseline of the worktree [root] for `change-weakens-test` in the hooks (ADR 012), as
 * `scan-tests --check-baseline-against` does. It reports a count above an earlier [State], a new entry, or a moved
 * baseline, and [Loosening] reports a configuration that checks less. The working tree sets its baseline path in its
 * own configuration file, and [config], which the hook reads, is the fallback. A state from before code-slop was set up
 * has no baseline that a change can raise.
 */
class BaselineGuard(
    private val root: Path,
    private val config: Config
) {
    /**
     * The baseline at a commit or in the working tree: the [commit] from which renames count, the baseline [path], and
     * the [text], null without a baseline. [adopted] is true when a baseline, a configuration file, or a vendored
     * manifest sets up code-slop there.
     */
    data class State(
        val commit: String?,
        val path: String,
        val text: String?,
        val adopted: Boolean = true
    )

    /** The baseline of [revision] at the path that its configuration sets, or null when [revision] is not a commit. */
    fun at(revision: String): State? {
        val commit = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}") ?: return null
        val path = runCatching { Renames.baselinePathAt(root, commit) }.getOrDefault(Baseline.DEFAULT_PATH)
        val text = Git.run(root, "show", "$commit:$path")
        return State(commit, path, text, text != null || setUp(root, commit))
    }

    /**
     * The baseline in the working tree, which a commit would take, at the path that the configuration in the working
     * tree sets. When that configuration cannot be read, the path comes from [config].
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
     * Whether [paths], relative to the root, include the baseline of [base], the baseline in the working tree, or a
     * configuration file.
     */
    fun concerns(
        paths: List<String>,
        base: State?
    ): Boolean {
        val names = setOfNotNull(base?.path, workingPath()) + Config.FILE_NAMES
        return paths.any { it in names }
    }

    /**
     * Reports what the baseline in the working tree allows beyond [base], which [label] names, such as `HEAD`. A null
     * [base], as in a repository without commits, is an empty baseline, and a base without code-slop always passes. The
     * notes give the steps to restore the baseline and show the exemption comment in the form that the repository uses.
     */
    fun check(
        base: State?,
        label: String
    ): CheckResult {
        // ADR-012 code-slop checked nothing before the commit that sets it up, so that commit may add any baseline
        if (base?.adopted == false) return CheckResult()
        val current = working()
        val before = base ?: State(null, current.path, null)
        val renames = before.commit?.let { Renames.since(root, it) }.orEmpty()
        val raises = Baseline.parse(current.text.orEmpty()).raisesOver(Baseline.parse(before.text.orEmpty()), renames)
        // ADR-012 a deleted baseline does not allow errors, which only makes the scan stricter, so the check passes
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
                "At $label, the scan did not allow errors because there was no baseline. Delete " +
                    "${current.path}$path, then fix each new error in the tests."
            } else {
                "Restore ${before.path} as it was at $label$command$path, then fix each new error in the tests."
            }
        return listOf(
            "The baseline counts only go down: scan-tests --update-baseline lowers a count and never raises it, " +
                "and CI fails on a baseline that allows more than the base of the change. $restore"
        ) + ExemptionExample(config).lines(root, errors)
    }

    companion object {
        const val RULE = "change-weakens-test"
        private const val SHORT = 12
        private val SETUP = Config.FILE_NAMES + VendoredTexts.MANIFEST

        /** Whether [commit] in [root] has a code-slop configuration file or the manifest of a vendored copy. */
        fun setUp(
            root: Path,
            commit: String
        ): Boolean = SETUP.any { Git.run(root, "cat-file", "-e", "$commit:$it") != null }
    }
}
