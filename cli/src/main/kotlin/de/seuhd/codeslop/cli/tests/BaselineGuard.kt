package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the baseline of the worktree [root] for `workaround` in the hooks (ADR 008), as
 * `check-baseline` does. It reports a count above an earlier [State], a new entry, or a moved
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
     * the [text], null without a baseline. [adopted] is true when a baseline or a configuration file sets up
     * code-slop there.
     */
    data class State(
        val commit: String?,
        val path: String,
        val text: String?,
        val adopted: Boolean = true
    )

    /**
     * The baseline of [revision] at the path that its configuration sets, or null when [revision] is not a commit.
     * Throws an [IOException] when Git cannot read a file of the commit that the answer needs.
     */
    fun at(revision: String): State? {
        val commit = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}") ?: return null
        val path = Renames.baselinePathAt(root, commit)
        val text = Renames.baselineAt(root, commit, path)
        return State(commit, path, text, text != null || setUp(root, commit))
    }

    /**
     * The baseline in the working tree, which a commit would take, at the path that the configuration in the working
     * tree sets. When that configuration cannot be read, the path comes from [config].
     */
    fun working(): State {
        val path = workingPath()
        val text = read(path)
        val adopted = text != null || SETUP.any { Files.isRegularFile(root.resolve(it)) }
        return State(Git.run(root, "rev-parse", "-q", "--verify", "HEAD"), path, text, adopted)
    }

    private fun read(path: String): String? =
        runCatching { RepositoryPaths.resolve(root, path, "[tests] baseline") }
            .getOrNull()
            ?.takeIf { Files.isRegularFile(it) }
            ?.let(Files::readString)

    private fun workingPath(): String =
        runCatching { Baseline.path(Config.load(root)) }.getOrElse { Baseline.path(config) }

    /**
     * Whether [paths], relative to the root, include the baseline of [revision], the baseline in the working tree, or a
     * configuration file.
     */
    fun concerns(
        paths: List<String>,
        revision: String
    ): Boolean {
        val names = setOf(Renames.baselinePathAt(root, revision), workingPath()) + SETUP
        return paths.any { it in names }
    }

    /**
     * Reports what the baseline in the working tree allows beyond [base], which [label] names, such as `HEAD`. A null
     * [base], as in a repository without commits, is an empty baseline, and a base without code-slop always passes. The
     * notes tell how to restore the baseline or to suppress a finding, only for a file that [advised] accepts.
     */
    fun check(
        base: State?,
        label: String,
        advised: (String) -> Boolean = { true }
    ): CheckResult {
        // ADR-008 code-slop checked nothing before the commit that sets it up, so that commit may add any baseline
        if (base?.adopted == false) return CheckResult()
        val current = working()
        val before = base ?: State(null, current.path, null)
        val renames = before.commit?.let { Renames.since(root, it) }.orEmpty()
        val earlier = Baseline.parse(before.text.orEmpty())
        val raises = Baseline.parse(current.text.orEmpty()).raisesOver(earlier, renames)
        val moves = "${before.path} to ${current.path}"
        // ADR-008 a deleted baseline does not allow errors, which only makes the scan stricter, so the check passes
        val issues =
            listOfNotNull(
                Issue(configuration(before), null, "The change moves the baseline from $moves.", kind = MOVED)
                    .takeIf { moved(before, current) }
            ) +
                raises.map { raise ->
                    Issue(
                        current.path,
                        null,
                        "The baseline allows ${raise.count} of ${raise.key.rule} in ${raise.key.path}, " +
                            "${raise.count - raise.allowed} more than at $label${base?.let(::had).orEmpty()}.",
                        kind = RAISED
                    )
                }
        val loosened = Loosening.issues(root, before.commit, label)
        val restore = loosened.firstOrNull { it.kind == Loosening.LOOSENED && advised(it.path) }?.path
        val notes =
            (if (issues.none { advised(it.path) }) emptyList() else advice(before, current, label, raises)) +
                listOfNotNull(restore?.let { row(ADVICE, loosening(before, label, it)) })
        return CheckResult(issues = issues + loosened, notes = notes)
    }

    // ADR-016 the file whose change moves the baseline: the configuration of the worktree, or that of [before] without
    // one
    private fun configuration(before: State): String =
        Config.files(root).firstOrNull() ?: before.commit?.let { committed(root, it) } ?: before.path

    private fun moved(
        before: State,
        current: State
    ): Boolean = current.path != before.path

    private fun had(before: State): String =
        if (before.text == null) ", which set up code-slop without a baseline at ${before.path}" else ""

    private fun loosening(
        before: State,
        label: String,
        path: String
    ): String {
        val committed = before.commit?.takeIf { Git.run(root, "cat-file", "-e", "$it:$path") != null }
        val command = committed?.let { ", such as with git checkout ${it.take(SHORT)} -- $path" }.orEmpty()
        return "The configuration of scan-tests only gets stricter in a change, and CI fails on such a " +
            "change as well. Restore $path as it was at $label$command, or ask the user to decide on the change."
    }

    private fun advice(
        before: State,
        current: State,
        label: String,
        raises: List<Baseline.Raise>
    ): List<String> {
        val command = before.commit?.let { ", such as with git checkout ${it.take(SHORT)} -- ${before.path}" }.orEmpty()
        val path = if (moved(before, current)) ", and set [tests] baseline back to ${before.path}" else ""
        val errors = raises.map { ScanIssue(it.key.path, 0, it.key.rule, Severity.ERROR, "") }
        val restore =
            when {
                before.text == null -> {
                    "At $label, the scan did not allow errors because there was no baseline. Delete " +
                        "${current.path}$path, then fix each new error in the tests."
                }

                before.path != current.path && path.isEmpty() -> {
                    "Lower each count in ${current.path} to the count of ${before.path} at $label, then fix each new " +
                        "error in the tests."
                }

                else -> {
                    "Restore ${before.path} as it was at $label$command$path, then fix each new error in the tests."
                }
            }
        return listOf(
            row(
                ADVICE,
                "The baseline counts only go down: update-baseline lowers a count and never raises it, " +
                    "and CI fails on a baseline that allows more than the base of the change. $restore"
            )
        ) + SuppressionExample(config).lines(root, errors)
    }

    companion object {
        /** The kind of the row of a baseline entry that allows more errors than the base of a change. */
        const val RAISED = "raised-baseline-count"
        private const val MOVED = "moved-baseline"
        private const val ADVICE = "advice"

        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        private const val SHORT = 12
        private val SETUP = Config.FILE_NAMES

        /** Whether [commit] in [root] has a code-slop configuration file, which a vendored copy needs. */
        fun setUp(
            root: Path,
            commit: String
        ): Boolean = committed(root, commit) != null

        private fun committed(
            root: Path,
            commit: String
        ): String? = SETUP.firstOrNull { Git.run(root, "cat-file", "-e", "$commit:$it") != null }
    }
}
