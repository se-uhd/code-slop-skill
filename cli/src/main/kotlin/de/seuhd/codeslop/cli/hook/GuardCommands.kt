package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * The commands of the push guard (ADR 015): `check-shell-command` and `check-git-directory-paths`. Each prints its
 * refusals on stderr and returns 1 for a refusal. Where Git finds no worktree or fails, each prints a row with the
 * cause and returns 2.
 */
object GuardCommands {
    /** `check-shell-command [--root <dir>]`: the refusals of the push guard for the shell command on stdin. */
    fun checkShellCommand(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf(Terminal.ROOT)).withoutArguments("check-shell-command")
        val command = terminal.input.readBytes().toString(Charsets.UTF_8)
        return HookCommands.inRepository(terminal, options) { root, _ ->
            HookCommands.report(terminal, refused(guard(root)?.command(command).orEmpty()))
        }
    }

    /**
     * `check-git-directory-paths [--root <dir>] <path>...`: the refusals of the push guard for a change of the files
     * [args], such as the file of an edit or the files of a patch.
     */
    fun checkGitDirectoryPaths(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf(Terminal.ROOT))
        if (options.positional.any { it.isBlank() }) throw UsageException("a path must not be empty")
        return HookCommands.inRepository(terminal, options) { root, _ ->
            val guard = guard(root)
            val refusals =
                options.positional.flatMap { path ->
                    guard?.edit(terminal.workingDir.resolve(path).normalize()).orEmpty()
                }
            HookCommands.report(terminal, refused(refusals))
        }
    }

    private fun guard(root: Path): ShellGuard? {
        val common = Git.commonDir(root)
        return if (common != null && ReviewRequirement.applies(root)) {
            ShellGuard(root, common) { GitHooksPath.orNone(ReviewRequirement.config(root)) }
        } else {
            null
        }
    }

    private fun refused(refusals: List<Refusal>): CheckResult =
        CheckResult(issues = refusals.map { Issue("", null, it.reason, kind = it.kind.key) })
}
