package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * A2 for the baseline of the worktree [root] in the hooks (ADR 012): a count above an earlier [State], a new entry, a
 * moved baseline, or a deleted one, by the comparison of `scan-tests --check-baseline-against`. [config] is the
 * configuration that the hook reads, and the baseline of the working tree is at the path of its own configuration.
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

    /** Whether [paths], relative to the root, name the baseline of [base] or of the working tree, or a config file. */
    fun concerns(
        paths: List<String>,
        base: State?
    ): Boolean {
        val names = setOfNotNull(base?.path, workingPath()) + Config.FILE_NAMES
        return paths.any { it in names }
    }

    /**
     * What the working tree lets the baseline allow beyond [base], which [label] names, such as `HEAD`, with the advice
     * on how to go on as notes. Without [base], as in a repository without a commit, nothing came before.
     */
    fun check(
        base: State?,
        label: String
    ): CheckResult {
        val current = working()
        val before = base ?: State(null, current.path, null)
        val renames = before.commit?.let { Renames.since(root, it) }.orEmpty()
        val raises = Baseline.parse(current.text.orEmpty()).raisesOver(Baseline.parse(before.text.orEmpty()), renames)
        val violations =
            listOfNotNull(
                Violation(before.path, null, "[$RULE] The change moves the baseline to ${current.path}.")
                    .takeIf { current.path != before.path },
                Violation(
                    before.path,
                    null,
                    "[$RULE] The change deletes the baseline, which allows " +
                        "${Baseline.parse(before.text.orEmpty()).counts.values.sum()} errors at $label."
                ).takeIf { before.text != null && current.text == null }
            ) +
                raises.map { (key, count, allowed) ->
                    Violation(
                        current.path,
                        null,
                        "[$RULE] The baseline allows $count of ${key.rule} in ${key.path}, " +
                            "${count - allowed} more than at $label."
                    )
                }
        val notes = if (violations.isEmpty()) emptyList() else advice(before, current, label, raises)
        return CheckResult(violations = violations, notes = notes)
    }

    /** How to go on: restore the baseline, then fix each error or allow it in the comment form of the repository. */
    private fun advice(
        before: State,
        current: State,
        label: String,
        raises: List<Baseline.Raise>
    ): List<String> {
        val command = before.commit?.let { ", such as with git checkout ${it.take(SHORT)} -- ${before.path}" }.orEmpty()
        val path = if (current.path == before.path) "" else ", and set [tests] baseline back to ${before.path}"
        val errors = raises.map { Finding(it.key.path, 0, it.key.rule, Severity.ERROR, "") }
        return listOf(
            "The baseline only falls: scan-tests --update-baseline lowers a count and never raises it, and CI fails " +
                "on a baseline that allows more than the base of the change. Restore ${before.path} as it was at " +
                "$label$command$path, then fix each new error of the tests."
        ) + HatchExample(config).lines(errors)
    }

    companion object {
        const val RULE = "A2"
        private const val SHORT = 12
    }
}
