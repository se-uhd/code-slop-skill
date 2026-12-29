package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path

/**
 * A check of a repository, such as the check of Markdown files. The command line runs a check as a subcommand, and
 * `check-files` and `check-changed-files` run it on the files of an edit. The interface is described in docs/design.md.
 */
interface Check {
    /** The name of the command, such as `check-markdown`. */
    val name: String

    /** Checks the target of [request] and returns the findings, the failures, and the notes. */
    fun check(request: CheckRequest): CheckResult
}

/**
 * The input of a check: the root of the worktree, the configuration of the repository, the target, and whether a note
 * may advise a change of the file at a path relative to the root ([advised]).
 */
data class CheckRequest(
    val root: Path,
    val config: Config,
    val target: CheckTarget,
    val advised: (String) -> Boolean = { true }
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
}

/**
 * A finding of a rule, which the command line prints as a row ([row]) with its [kind], the name of what the check
 * found. [suppressible] is true when a suppression comment can cover it (ADR 005).
 */
data class Issue(
    val path: String,
    val line: Int?,
    val message: String,
    val suppressible: Boolean = false,
    val kind: String = ""
) {
    override fun toString(): String = row(kind, message, path, line)
}

/**
 * A row of the output of a command: `path:line: [kind] message`, `path: [kind] message` without a line, or
 * `[kind] message` without a place. The [kind] names what the row found, such as `missing-file`.
 */
fun row(
    kind: String,
    message: String,
    path: String = "",
    line: Int? = null
): String {
    val text = if (kind.isEmpty()) message else "[$kind] $message"
    return when {
        path.isEmpty() -> text
        line == null -> "$path: $text"
        else -> "$path:$line: $text"
    }
}

/**
 * The result of a check. A failure is the reason why a check could not run, such as a file that it could not read. A
 * note goes with the findings, such as the advice to enable the Git hooks, and does not change the exit code.
 */
data class CheckResult(
    val issues: List<Issue> = emptyList(),
    val failures: List<String> = emptyList(),
    val notes: List<String> = emptyList()
) {
    /** The exit code of a command (ADR 017): 1 for findings, 2 for a check that could not run, and 0 otherwise. */
    val exitCode: Int
        get() =
            when {
                issues.isNotEmpty() -> EXIT_ISSUES
                failures.isNotEmpty() -> EXIT_FAILURE
                else -> EXIT_CLEAN
            }

    operator fun plus(other: CheckResult): CheckResult =
        CheckResult(issues + other.issues, failures + other.failures, notes + other.notes)

    companion object {
        // ADR-017 0 for no finding, 1 for a finding or a refusal, and 2 for a usage error or a check that could not run
        const val EXIT_CLEAN = 0
        const val EXIT_ISSUES = 1
        const val EXIT_FAILURE = 2
    }
}
