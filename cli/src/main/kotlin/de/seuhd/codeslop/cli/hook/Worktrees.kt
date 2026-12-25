package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The worktrees that a command works in: those of the repository at [project], or of any repository when [project]
 * is null.
 */
class Worktrees(
    project: Path?
) {
    private val projectCommonDir = project?.let(Git::commonDir)

    /** Returns the root of the worktree that contains [dir], or null when [dir] is not in a worktree of the project. */
    fun of(dir: Path): Path? {
        val root = Git.toplevel(dir) ?: return null
        return root.takeIf { projectCommonDir == null || Git.commonDir(root) == projectCommonDir }
    }

    /** Groups [files] by the root of their worktree, and drops the files outside these worktrees. */
    fun group(files: List<Path>): Map<Path, List<Path>> =
        files
            .groupBy { it.parent }
            .mapNotNull { [dir, paths] -> dir?.let(::of)?.let { it to paths } }
            .groupBy({ it.first }, { it.second })
            .mapValues { [_, paths] -> paths.flatten() }

    /** The existing regular [files], relative to the worktree [root], without the files that Git ignores. */
    fun relative(
        root: Path,
        files: List<Path>
    ): List<String> {
        val paths =
            files.filter { Files.isRegularFile(it) }.map { root.relativize(it.toRealPath()).toString() }.distinct()
        val ignored = Git.ignored(root, paths)
        return paths.filter { it !in ignored }
    }

    /** Returns [files], deleted ones included, relative to [root], through the real path of each parent directory. */
    fun named(
        root: Path,
        files: List<Path>
    ): List<String> =
        files
            .mapNotNull { file -> real(file)?.let { runCatching { root.relativize(it).toString() }.getOrNull() } }
            .distinct()

    /**
     * The path of [file] through the real path of its parent directory, the same for one file however the agent spells
     * its path, or null when its parent does not exist.
     */
    fun real(file: Path): Path? = runCatching { file.parent.toRealPath().resolve(file.fileName) }.getOrNull()

    /** The common Git directory of the worktree [root], which all worktrees of its repository share. */
    fun commonDir(root: Path): Path = Git.commonDir(root) ?: root.resolve(".git")
}

internal fun Check.runSafely(
    root: Path,
    config: Config,
    target: CheckTarget
): CheckResult =
    runCatching { check(CheckRequest(root, config, target)) }
        .getOrElse { CheckResult(failures = listOf(row(FAILED_CHECK, "$name failed: $it"))) }

internal fun CheckResult.blocking(): CheckResult =
    copy(issues = issues + failures.map(::failureIssue), failures = emptyList())

// ADR-016 a failure as a finding of its place, `path: [kind] message` or `[kind] message`, so that a session names
// the failure of a file once. Each check writes its failures in one of these forms
private fun failureIssue(failure: String): Issue {
    val row = FAILURE_ROW.matchEntire(failure) ?: error("The failure is no row with a kind: $failure")
    val [path, kind, message] = row.destructured
    return Issue(path, null, message, kind = kind)
}

private val FAILURE_ROW = Regex("""(?:(.+?): )?\[([a-z][a-z0-9-]*)] (.*)""", RegexOption.DOT_MATCHES_ALL)
private const val FAILED_CHECK = "failed-check"
private const val FAILED_COMPARISON = "failed-comparison"

internal fun textChecks(
    root: Path,
    config: Config,
    relative: List<String>
): CheckResult {
    val markdown = relative.filter(MarkdownFiles::markdown)
    val code = relative.filter { Languages.of(root, it) != null }
    return listOf(
        Triple("markdown", Checks.markdown, markdown),
        Triple("comments", Checks.comments, code)
    ).filter { [key, _, paths] -> paths.isNotEmpty() && config.hookEnabled(key) }
        .fold(CheckResult()) { sum, [_, check, paths] ->
            sum + check.runSafely(root, config, CheckTarget.Files(paths.map { Path.of(it) }))
        }
}

internal fun Config.hookEnabled(key: String): Boolean =
    bool("hook.$key") != false && (key != "comments" || strings("comments.languages") != null)

// ADR-005 the findings of workaround of the comparison with [base], which reads no suppression comment, and the
// failure to compare a file
internal fun weakening(
    root: Path,
    config: Config,
    base: String,
    paths: List<String>
): CheckResult =
    runCatching { CheckResult(issues = Weakening(root, config, base).issues(paths)) }
        .getOrElse {
            val advice = "Check by hand whether the change weakens the tests."
            val failure =
                if (it is Weakening.Failure) {
                    val text = it.message.orEmpty()
                    row(FAILED_COMPARISON, "${text.substringAfter(": ")}. $advice", text.substringBefore(": "))
                } else {
                    row(FAILED_COMPARISON, "${Weakening.RULE} failed: $it. $advice")
                }
            CheckResult(failures = listOf(failure))
        }

internal fun guarded(
    root: Path,
    config: Config,
    base: BaselineGuard.State?,
    label: String
): CheckResult =
    runCatching { BaselineGuard(root, config).check(base, label) }
        .getOrElse { CheckResult(failures = listOf(row(FAILED_CHECK, "${Weakening.RULE} failed: $it"))) }
