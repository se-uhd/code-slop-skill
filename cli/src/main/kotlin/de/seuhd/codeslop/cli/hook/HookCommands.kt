package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Command
import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The commands for the hooks of an agentic coding tool, with plain arguments (ADR 017). Each prints its findings, its
 * refusals, and its notes on stderr. It returns 0 without a finding, 1 with findings or a refusal, and 2 when a check
 * could not run. Where Git finds no worktree or fails, each prints a row with the cause and returns 2.
 */
object HookCommands {
    /** The commands, in the order of the usage. */
    val COMMANDS: List<Command> =
        listOf(
            Command(
                "record-changed-files",
                "[--root <dir>]... --session <id>",
                "record the changed and the untracked files at the start of a session",
                options = false,
                run = ::recordChangedFiles
            ),
            Command(
                "check-files",
                "[--root <dir>] [--session <id>] <path>...",
                "check the files of an edit on the lines that differ from HEAD",
                options = false,
                run = ::checkFiles
            ),
            Command(
                "check-changed-files",
                "[--root <dir>]... [--session <id>]",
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

    /** `record-changed-files [--root <dir>]... --session <id>`: the changed files at the start of a session. */
    fun recordChangedFiles(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options =
            Options.parse(args, valued = setOf(Terminal.ROOT, SESSION)).withoutArguments("record-changed-files")
        return inWorktrees(terminal, terminal.roots(options)) { roots ->
            val session = options.value(SESSION) ?: throw UsageException("name the session with $SESSION <id>")
            report(terminal, CheckResult(failures = TurnEnd(roots).record(session)))
        }
    }

    /** `check-files [--root <dir>] [--session <id>] <path>...`: the checks of the files that an edit changed. */
    fun checkFiles(
        terminal: Terminal,
        args: List<String>
    ): Int =
        inRepository(terminal, Options.parse(args, valued = setOf(Terminal.ROOT, SESSION))) { root, options ->
            val paths = options.positional.map { terminal.workingDir.resolve(it).normalize() }
            report(terminal, FileChecks(root).check(paths, options.value(SESSION)))
        }

    /** `check-changed-files [--root <dir>]... [--session <id>]`: the checks of the changed files of a turn. */
    fun checkChangedFiles(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options =
            Options.parse(args, valued = setOf(Terminal.ROOT, SESSION)).withoutArguments("check-changed-files")
        return inWorktrees(terminal, terminal.roots(options)) { roots ->
            val end = TurnEnd(roots).check(options.value(SESSION))
            end.worktrees.forEach { [root, outcome] -> print(terminal, root, outcome, end.blocks) }
            val failures = end.worktrees.values.flatMap { it.failures }
            if (end.blocks) CheckResult.EXIT_ISSUES else CheckResult(failures = failures).exitCode
        }
    }

    private fun print(
        terminal: Terminal,
        root: Path,
        outcome: ChangedFiles.Outcome,
        blocks: Boolean
    ) {
        val count = outcome.issues.size
        val heading =
            if (blocks) {
                row(BLOCKING_ISSUES, "findings in the changed files of $root ($count):", NAME)
            } else {
                row(REMAINING_ISSUES, "the changed files of $root still have findings ($count), $NO_BLOCK:", NAME)
            }
        // ADR-016 the notes come before the findings of the other files, since no advice concerns these files
        val text = "findings in files of $root that did not change in this session (${outcome.others.size}), $LEAVE:"
        listOf(
            listOf(heading).takeIf { count > 0 }.orEmpty(),
            outcome.issues.map { it.toString() },
            outcome.failures,
            outcome.notes,
            listOf(row(OTHER_ISSUES, text, NAME)).takeIf { outcome.others.isNotEmpty() }.orEmpty(),
            outcome.others.map { it.toString() }
        ).flatten()
            .forEach(terminal.err::println)
    }

    internal fun inRepository(
        terminal: Terminal,
        options: Options,
        action: (Path, Options) -> Int
    ): Int = inWorktrees(terminal, listOf(terminal.root(options))) { action(it.single(), options) }

    // ADR-017 a command acts only in the worktrees of --root or in that of the working directory, and exits 2 with a
    // row that gives the cause where Git finds no worktree or fails
    private fun inWorktrees(
        terminal: Terminal,
        roots: List<Path>,
        action: (List<Path>) -> Int
    ): Int {
        val search = listOf("rev-parse", "--show-toplevel")
        val missing =
            roots.mapNotNull { root ->
                val found = Git.exec(root, search)
                if (found?.code == 0) null else failedCall(root, "The command did not run", search, found)
            }
        return if (missing.isEmpty()) action(roots) else report(terminal, CheckResult(failures = missing))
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

    internal const val NAME = "code-slop"
    private const val BLOCKING_ISSUES = "blocking-issues"
    private const val REMAINING_ISSUES = "remaining-issues"
    private const val OTHER_ISSUES = "issues-outside-the-session"
    private const val LEAVE = "which do not block the end of the turn. Leave these files as they are"
    private const val SESSION = "--session"
    private const val NO_BLOCK =
        "and check-changed-files does not block again, because every finding of its last block remains or a finding " +
            "is new"
}
