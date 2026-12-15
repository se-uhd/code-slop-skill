package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.checks.CommitCheck
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.writing.TextKind
import java.nio.file.Files
import java.nio.file.Path

/**
 * The worktrees that the hook works in: those of the repository at [project], or of any repository when [project] is
 * null. Each repository keeps its session records in its common Git directory.
 */
class Worktrees(
    val project: Path?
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
            .mapNotNull { (dir, paths) -> dir?.let(::of)?.let { it to paths } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, paths) -> paths.flatten() }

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
            .mapNotNull { file ->
                runCatching { root.relativize(file.parent.toRealPath().resolve(file.fileName)).toString() }
                    .getOrNull()
            }.distinct()

    /** The common Git directory of the worktree [root], which all worktrees of its repository share. */
    fun commonDir(root: Path): Path = Git.commonDir(root) ?: root.resolve(".git")

    /** The record of the session [sessionId] in the repository of the worktree [root]. */
    fun session(
        root: Path,
        sessionId: String?
    ): Session = Session(Session.stateDir(commonDir(root)), sessionId, root)
}

internal fun Check.runSafely(
    root: Path,
    config: Config,
    target: CheckTarget,
    fix: Boolean = false
): CheckResult =
    runCatching { check(CheckRequest(root, config, target, fix)) }
        .getOrElse { CheckResult(failures = listOf("$name failed: $it")) }

internal fun CheckResult.blocking(): CheckResult =
    copy(
        violations = violations + failures.map { Violation(it.substringBefore(": "), null, it.substringAfter(": ")) },
        failures = emptyList()
    )

internal fun textChecks(
    root: Path,
    config: Config,
    relative: List<String>,
    fix: Boolean
): CheckResult {
    val markdown = relative.filter { it.lowercase().endsWith(".md") }
    val code = relative.filter { Languages.of(root, it) != null }
    return listOf(
        Triple("markdown", Checks.markdown, markdown),
        Triple("comments", Checks.comments, code),
        Triple("messages", Checks.messages, code)
    ).filter { (key, _, paths) -> paths.isNotEmpty() && config.hookEnabled(key) }
        .fold(CheckResult()) { sum, (key, check, paths) ->
            sum +
                check.runSafely(
                    root,
                    config,
                    CheckTarget.Files(paths.map { Path.of(it) }),
                    fix =
                        fix && key == "markdown"
                )
        }
}

internal fun Config.hookEnabled(key: String): Boolean =
    bool("hook.$key") != false &&
        when (key) {
            "comments" -> {
                strings("comments.languages") != null || TextKind.COMMENT.key in strings("writing.kinds").orEmpty()
            }

            "commit" -> {
                CommitCheck.configured(this)
            }

            else -> {
                true
            }
        }

internal fun weakened(
    root: Path,
    config: Config,
    base: String,
    paths: List<String>
): CheckResult = weakening(root, config, base, paths).blocking()

// ADR-005 the findings of change-weakens-test, which an exemption comment can cover, apart from the failure to compare
// a file, which no comment can cover
internal fun weakening(
    root: Path,
    config: Config,
    base: String,
    paths: List<String>
): CheckResult =
    runCatching { CheckResult(violations = Weakening(root, config, base).violations(paths)) }
        .getOrElse {
            val failure = if (it is Weakening.Failure) it.message else "${Weakening.RULE} failed: ${it.message ?: it}"
            CheckResult(failures = listOf("$failure. Check by hand whether the change weakens the tests."))
        }

internal fun guarded(
    root: Path,
    config: Config,
    base: BaselineGuard.State?,
    label: String
): CheckResult =
    runCatching { BaselineGuard(root, config).check(base, label) }
        .getOrElse { CheckResult(failures = listOf("${BaselineGuard.RULE} failed: $it")) }
