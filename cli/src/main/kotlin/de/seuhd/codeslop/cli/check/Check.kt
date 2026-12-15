package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path

/**
 * A check of a repository, such as the check of commit messages. The command line runs a check as a subcommand, and the
 * hook dispatcher runs it after a tool call of an agent. The interface is described in docs/design.md.
 */
interface Check {
    /** The name of the subcommand, such as `check-commit`. */
    val name: String

    /** Checks the target of [request] and returns the violations, the failures, and the notes. */
    fun check(request: CheckRequest): CheckResult
}

/**
 * The input of a check: the root of the worktree, the configuration of the repository, and the target. With [fix], a
 * check writes what it can generate, such as the lists of the rule files, before it checks. [only] names one part of a
 * check, such as `rule-index` of `check-markdown`. With [drafts], a comment may point to a draft decision record where
 * the configuration allows it.
 */
data class CheckRequest(
    val root: Path,
    val config: Config,
    val target: CheckTarget,
    val fix: Boolean = false,
    val only: String? = null,
    val drafts: Boolean = false
)

/** What a check inspects. */
sealed interface CheckTarget {
    /**
     * Files relative to the root of the worktree. An empty list stands for every file of the repository that the check
     * covers, which is what the build and CI check.
     */
    data class Files(
        val paths: List<Path>
    ) : CheckTarget

    /** The commits of a revision range, such as `HEAD^!` after a commit or `origin/main..HEAD` in CI. */
    data class Commits(
        val range: String
    ) : CheckTarget

    /** The file that holds the message of a commit that Git is about to make, as the commit-msg hook receives it. */
    data class MessageFile(
        val path: Path
    ) : CheckTarget
}

/**
 * A violation of a rule, which the command line prints as `path:line: message`, or as `path: message` when the rule
 * concerns the whole file or a commit.
 */
data class Violation(
    val path: String,
    val line: Int?,
    val message: String
) {
    override fun toString(): String =
        when {
            path.isEmpty() -> message
            line == null -> "$path: $message"
            else -> "$path:$line: $message"
        }
}

/**
 * The result of a check. A failure is the reason why a check could not run, such as a file that it could not read. A
 * note does not block and goes to the agent as additional context, such as the advice to enable the Git hooks.
 */
data class CheckResult(
    val violations: List<Violation> = emptyList(),
    val failures: List<String> = emptyList(),
    val notes: List<String> = emptyList()
) {
    /** The exit code of a hook of Claude Code: 2 for violations, which block, 1 for a failed check, and 0 otherwise. */
    val exitCode: Int
        get() =
            when {
                violations.isNotEmpty() -> EXIT_VIOLATIONS
                failures.isNotEmpty() -> EXIT_FAILURE
                else -> EXIT_CLEAN
            }

    operator fun plus(other: CheckResult): CheckResult =
        CheckResult(violations + other.violations, failures + other.failures, notes + other.notes)

    companion object {
        const val EXIT_CLEAN = 0
        const val EXIT_FAILURE = 1
        const val EXIT_VIOLATIONS = 2
    }
}
