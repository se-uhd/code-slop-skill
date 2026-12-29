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
import de.seuhd.codeslop.cli.util.GitTree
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

    /** The existing regular [files], relative to the worktree [root]. */
    fun relative(
        root: Path,
        files: List<Path>
    ): List<String> =
        files.filter { Files.isRegularFile(it) }.map { root.relativize(it.toRealPath()).toString() }.distinct()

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
    target: CheckTarget,
    advised: (String) -> Boolean = { true }
): CheckResult =
    runCatching { check(CheckRequest(root, config, target, advised)) }
        .getOrElse { CheckResult(failures = listOf(row(FAILED_CHECK, "$name failed: $it"))) }

internal fun CheckResult.blocking(): CheckResult =
    copy(issues = issues + failures.map(::failureIssue), failures = emptyList())

// ADR-016 a failure as a finding of its place, so that a session names the failure of a file once. Each check writes
// its failures in the form of [row]
private fun failureIssue(failure: String): Issue {
    val row = FAILURE_ROW.matchEntire(failure) ?: error("The failure is no row with a kind: $failure")
    val [path, line, kind, message] = row.destructured
    return Issue(path, line.toIntOrNull(), message, kind = kind)
}

private val FAILURE_ROW = Regex("""(?:(.+?)(?::(\d+))?: )?\[([a-z][a-z0-9-]*)] (.*)""", RegexOption.DOT_MATCHES_ALL)
private const val FAILED_CHECK = "failed-check"
private const val FAILED_GIT_CALL = "failed-git-call"
private const val UNREADABLE_CONFIGURATION = "unreadable-configuration-file"
private const val INVALID_CONFIGURATION = "invalid-configuration"
private const val DEFAULTS = "The checks used the default settings and left out the check of the baseline"

// ADR-017 the row of the failed call `git args` in [root], with its [effect] on the check and the first line of the
// message of Git. The [output] is null when Git did not start
internal fun failedCall(
    root: Path,
    effect: String,
    args: List<String>,
    output: Git.Output?
): String {
    val reason = output?.run { error.lines().first().ifEmpty { "exit code $code" } } ?: "Git did not start"
    val message = "$effect, because git ${args.joinToString(" ")} failed in $root: $reason"
    return row(FAILED_GIT_CALL, message, HookCommands.NAME)
}

// ADR-017 the row of a [config] of [revision] that Git cannot read or that is not TOML, since its settings can turn on
// a check
internal fun unusable(
    root: Path,
    config: Config,
    revision: String = "HEAD"
): List<String> {
    val [kind, cause] =
        when {
            config === Config.UNREADABLE -> UNREADABLE_CONFIGURATION to "Git cannot read the configuration"
            config === Config.INVALID -> INVALID_CONFIGURATION to "the configuration is not valid TOML"
            else -> return emptyList()
        }
    val message = "$DEFAULTS, because $cause at $revision in $root."
    return listOf(row(kind, message, HookCommands.NAME))
}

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
            // ADR-016 without the notes, such as that on a missing ADR template, which would appear after each edit
            sum + check.runSafely(root, config, CheckTarget.Files(paths.map { Path.of(it) })).copy(notes = emptyList())
        }
}

internal fun Config.hookEnabled(key: String): Boolean =
    bool("hook.$key") != false && (key != "comments" || strings("comments.languages") != null)

// ADR-005 the findings of workaround of the comparison of [paths] with [base], which reads no suppression comment. The
// paths include the files that the change deletes
internal fun weakening(
    root: Path,
    config: Config,
    base: GitTree,
    paths: List<String>
): CheckResult =
    runCatching { CheckResult(issues = Weakening(root, config, base).issues(paths)) }
        .getOrElse {
            val message = "${Weakening.RULE} failed: $it. ${Weakening.BY_HAND}"
            CheckResult(failures = listOf(row(Weakening.FAILED, message)))
        }

// ADR-008 the check of `check-baseline` against [revision], only when one of the files [named] concerns it if they are
// given. Without a usable [config] of the revision, the path of its baseline is not known ([unusable])
internal fun guarded(
    root: Path,
    config: Config,
    revision: String,
    named: List<String>? = null,
    advised: (String) -> Boolean = { true }
): CheckResult =
    runCatching {
        val guard = BaselineGuard(root, config)
        val usable = config !== Config.UNREADABLE && config !== Config.INVALID
        val concerned = usable && (named == null || guard.concerns(named, revision))
        if (concerned) guard.check(guard.at(revision), revision, advised) else CheckResult()
    }.getOrElse { CheckResult(failures = listOf(row(FAILED_CHECK, "${Weakening.RULE} failed: $it"))) }
