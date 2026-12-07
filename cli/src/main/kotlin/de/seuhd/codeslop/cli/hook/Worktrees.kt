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
import de.seuhd.codeslop.cli.util.GitFacts
import de.seuhd.codeslop.cli.writing.TextKind
import java.nio.file.Files
import java.nio.file.Path

/**
 * The worktrees that the hook acts in: those of the repository of [project], or of any repository when [project] is
 * null, with the session records in the common Git directory of each repository. One decision of the hook makes one,
 * whose [facts] keep the answers of Git for the decision ([GitFacts]).
 */
class Worktrees(
    val project: Path?,
    val facts: GitFacts = GitFacts()
) {
    private val projectCommonDir by lazy { project?.let(facts::commonDir) }

    /** The root of the worktree that holds [dir], if it belongs to the repository of the project. */
    fun of(dir: Path): Path? {
        val location = facts.location(dir)
        val root = location.toplevel ?: return null
        return root.takeIf { projectCommonDir == null || location.commonDir == projectCommonDir }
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
    ): List<String> {
        val paths =
            files.filter { Files.isRegularFile(it) }.map { root.relativize(it.toRealPath()).toString() }.distinct()
        val ignored = Git.ignored(root, paths)
        return paths.filter { it !in ignored }
    }

    /** [files], also deleted ones, relative to the worktree [root] by the real path of their directory. */
    fun named(
        root: Path,
        files: List<Path>
    ): List<String> =
        files
            .mapNotNull { file ->
                runCatching { root.relativize(file.parent.toRealPath().resolve(file.fileName)).toString() }
                    .getOrNull()
            }.distinct()

    private val committed = mutableMapOf<Pair<Path, String>, Config>()

    /**
     * The configuration that the commit [revision] of the worktree [root] holds, as [Config.committed] reads it. The
     * decision reads it once, since no hook moves HEAD or the upstream branch.
     */
    fun committed(
        root: Path,
        revision: String
    ): Config = committed.getOrPut(root to revision) { Config.committed(root, revision) }

    /** The configuration of the turn in the worktree [root] by the [record] of the session. */
    fun config(
        root: Path,
        record: Session.Record
    ): Config = record.config(root, ::committed)

    /** The common Git directory of the worktree [root], which all worktrees of its repository share. */
    fun commonDir(root: Path): Path = facts.commonDir(root) ?: root.resolve(".git")

    /** The record of the session [sessionId] in the repository of the worktree [root]. */
    fun session(
        root: Path,
        sessionId: String?
    ): Session = Session(Session.stateDir(commonDir(root)), sessionId)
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
): CheckResult =
    runCatching { CheckResult(violations = Weakening(root, config, base).violations(paths)) }
        .getOrElse { CheckResult(failures = listOf("${Weakening.RULE} failed: $it")) }

internal fun guarded(
    root: Path,
    config: Config,
    base: BaselineGuard.State?,
    label: String
): CheckResult =
    runCatching { BaselineGuard(root, config).check(base, label) }
        .getOrElse { CheckResult(failures = listOf("${BaselineGuard.RULE} failed: $it")) }
