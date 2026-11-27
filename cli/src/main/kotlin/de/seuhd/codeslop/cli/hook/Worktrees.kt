package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The worktrees that the hook acts in: those of the repository of [project], or of any repository when [project] is
 * null, with the session records in the common Git directory of each repository.
 */
class Worktrees(
    val project: Path?
) {
    private val projectCommonDir = project?.let(Git::commonDir)

    /** The root of the worktree that holds [dir], if it belongs to the repository of the project. */
    fun of(dir: Path): Path? {
        val root = Git.toplevel(dir) ?: return null
        return root.takeIf { projectCommonDir == null || Git.commonDir(root) == projectCommonDir }
    }

    /** [files] by the root of the worktree that holds them, without the files outside of these worktrees. */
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
    ): List<String> =
        files
            .filter { Files.isRegularFile(it) }
            .map { root.relativize(it.toRealPath()).toString() }
            .filter { !Git.ignored(root, it) }
            .distinct()

    /** [files], also deleted ones, relative to the worktree [root] by the real path of their folder. */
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
    ): Session = Session(Session.stateDir(commonDir(root)), sessionId)
}

/** Runs [check] on [target] and turns an exception into a failure, so that one broken check stops no other. */
internal fun Check.runSafely(
    root: Path,
    config: Config,
    target: CheckTarget,
    fix: Boolean = false
): CheckResult =
    runCatching { check(CheckRequest(root, config, target, fix)) }
        .getOrElse { CheckResult(failures = listOf("$name failed: $it")) }

/**
 * The checks of the texts of the files [relative] of the worktree [root]: the Markdown check of the Markdown files and
 * the comment check of the files of a language, each unless `[hook]` turns it off. With [fix], the Markdown check
 * first writes what it generates.
 */
internal fun textChecks(
    root: Path,
    config: Config,
    relative: List<String>,
    fix: Boolean
): CheckResult {
    val markdown = relative.filter { it.lowercase().endsWith(".md") }
    val code = relative.filter { Languages.of(it) != null }
    return listOf(Triple("markdown", Checks.markdown, markdown), Triple("comments", Checks.comments, code))
        .filter { (key, _, paths) -> paths.isNotEmpty() && config.hookEnabled(key) }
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

/** Whether `[hook] <key>` of [this] configuration is not false; the comment check needs `[comments] languages` too. */
internal fun Config.hookEnabled(key: String): Boolean =
    bool("hook.$key") != false && (key != "comments" || strings("comments.languages") != null)

/** A2: what the change of [paths] since [base] weakens in the worktree [root] (`Weakening`). */
internal fun weakened(
    root: Path,
    config: Config,
    base: String,
    paths: List<String>
): CheckResult =
    runCatching { CheckResult(violations = Weakening(root, config, base).violations(paths)) }
        .getOrElse { CheckResult(failures = listOf("${Weakening.RULE} failed: $it")) }

/**
 * A2 of the baseline (ADR 012): what the working tree of [root] lets the baseline allow beyond [base], which [label]
 * names, with the advice on how to go on as notes.
 */
internal fun guarded(
    root: Path,
    config: Config,
    base: BaselineGuard.State?,
    label: String
): CheckResult =
    runCatching { BaselineGuard(root, config).check(base, label) }
        .getOrElse { CheckResult(failures = listOf("${BaselineGuard.RULE} failed: $it")) }
