package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.ProtectedPaths.CONFIG
import de.seuhd.codeslop.cli.hook.ProtectedPaths.WORKTREE_CONFIG
import java.nio.file.Path

// ADR-016 the Git configuration files that the guard protects, for GuardedPaths. They are config and config.worktree of
// the common Git directory git and config.worktree of each linked worktree. The check compares real paths, so a link
// does not hide such a file, and a file of the same name elsewhere, such as a test fixture, is not one
internal class ConfigFiles(
    git: Path
) {
    private val worktrees = git.resolve("worktrees")

    private val files = listOf(git.resolve(CONFIG), git.resolve(WORKTREE_CONFIG)).map(FolderWords::canonical)

    /**
     * The refusal of [command], which writes the files [written], or null. A configuration file counts only when the
     * command writes or removes it. [resolve] gives the canonical path of a word in the directory of the command.
     */
    fun refusal(
        command: ShellLine.Command,
        written: List<String>,
        resolve: (String) -> Path?
    ): String? {
        // ADR-016 a move and a removal also change their sources
        val paths = written + FileWriters.removed(command)
        return Answers.CONFIG_FILE.takeIf { paths.any { contains(resolve(it)) } }
    }

    /** Whether [path] is a configuration file of the main worktree or of a linked worktree. */
    fun contains(path: Path?): Boolean =
        path != null &&
            (path in files || (path.fileName?.toString() == WORKTREE_CONFIG && path.parent?.parent == worktrees))
}
