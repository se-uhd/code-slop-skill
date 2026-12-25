package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Command
import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The commands for the hooks of an agentic coding tool, with plain arguments (ADR 017). Each prints its findings, its
 * refusals, and its notes on stderr. It returns 0 without a finding, 1 with findings or a refusal, and 2 when it cannot
 * run. Outside a Git repository, each returns 0 without output.
 */
object HookCommands {
    /** The commands, in the order of the usage. */
    val COMMANDS: List<Command> =
        listOf(
            Command(
                "check-files",
                "[--root <dir>] [--session <id>] <path>...",
                "check the files of an edit on the lines that differ from HEAD",
                options = false,
                run = ::checkFiles
            ),
            Command(
                "check-changed-files",
                "[--root <dir>] [--session <id>]",
                "check the changed and the untracked files at the end of a turn",
                options = false,
                run = ::checkChangedFiles
            ),
            Command(
                "check-shell-command",
                "[--root <dir>] < <command>",
                "refuse a shell command that skips the pre-push hook",
                options = false,
                run = GuardCommands::checkShellCommand
            ),
            Command(
                "check-git-directory-paths",
                "[--root <dir>] <path>...",
                "refuse a change of a file in the Git directory that the pre-push hook needs",
                options = false,
                run = GuardCommands::checkGitDirectoryPaths
            )
        )

    /** `check-files [--root <dir>] [--session <id>] <path>...`: the checks of the files that an edit changed. */
    fun checkFiles(
        terminal: Terminal,
        args: List<String>
    ): Int =
        inRepository(terminal, Options.parse(args, valued = setOf(Terminal.ROOT, SESSION))) { root, options ->
            val paths = options.positional.map { terminal.workingDir.resolve(it).normalize() }
            report(terminal, FileChecks(root).check(paths, options.value(SESSION)))
        }

    /** `check-changed-files [--root <dir>] [--session <id>]`: the checks of the changed files of a turn. */
    fun checkChangedFiles(
        terminal: Terminal,
        args: List<String>
    ): Int =
        inRepository(
            terminal,
            Options.parse(args, valued = setOf(Terminal.ROOT, SESSION)).withoutArguments("check-changed-files")
        ) { root, options ->
            val outcome = ChangedFiles(root).check(options.value(SESSION))
            val issues = outcome.issues.map { it.toString() }
            val heading =
                when {
                    issues.isEmpty() -> {
                        null
                    }

                    outcome.blocks -> {
                        row(BLOCKING_ISSUES, "findings in the changed files (${issues.size}):", NAME)
                    }

                    else -> {
                        row(
                            REMAINING_ISSUES,
                            "the changed files still have findings (${issues.size}), $NOT_A_SUBSET:",
                            NAME
                        )
                    }
                }
            listOf(listOfNotNull(heading), issues, outcome.notes).flatten().forEach(terminal.err::println)
            if (outcome.blocks) CheckResult.EXIT_ISSUES else CheckResult.EXIT_CLEAN
        }

    // ADR-017 a command acts only in the worktree of --root or of the working directory, and exits 0 outside one
    internal fun inRepository(
        terminal: Terminal,
        options: Options,
        action: (Path, Options) -> Int
    ): Int {
        val root = terminal.root(options)
        return if (Git.toplevel(root) == null) CheckResult.EXIT_CLEAN else action(root, options)
    }

    internal fun report(
        terminal: Terminal,
        result: CheckResult
    ): Int {
        listOf(
            result.issues.map { it.toString() },
            result.failures,
            result.notes
        ).flatten().forEach(terminal.err::println)
        return result.exitCode
    }

    private const val NAME = "code-slop"
    private const val BLOCKING_ISSUES = "blocking-issues"
    private const val REMAINING_ISSUES = "remaining-issues"
    private const val SESSION = "--session"
    internal const val NOT_A_SUBSET =
        "and check-changed-files does not block again, because they are not a strict subset of the findings of its " +
            "last block"
}
