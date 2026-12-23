package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Git hooks of a repository, in the folder of `[hook] git-hooks-path`, relative to the worktree root
 * (`.githooks` by default). Git runs them when its hooks directory is that folder in the current worktree or in the
 * main worktree. `git rev-parse --git-path hooks` resolves the hooks directory in any form of `core.hooksPath`.
 */
object GitHooks {
    /**
     * Returns advice to enable the hooks when the worktree [root] has them and Git does not run them, or no notes. A
     * `[hook] git-hooks-path` of another type names no folder, so it gives no note ([GitHooksPath.orNone]).
     */
    fun notes(
        root: Path,
        config: Config
    ): List<String> {
        val path = GitHooksPath.orNone(config)
        if (path.isEmpty() || !Files.isDirectory(root.resolve(path)) || enabled(root, path)) return emptyList()
        return listOf(
            row(
                "disabled-git-hooks",
                "Git does not check commit messages, because the Git hooks of this repository are off in this " +
                    "clone. Enable them with git config core.hooksPath $path."
            )
        )
    }

    // ADR-009 whether the hooks directory of Git is the same file as the folder [path] of the worktree [root] or of the
    // main worktree. A folder that is missing, as in a worktree on a commit that is older than it, counts as off
    private fun enabled(
        root: Path,
        path: String
    ): Boolean {
        val hooksDirectory =
            Git.run(root, "rev-parse", "--path-format=absolute", "--git-path", "hooks")?.let(Path::of) ?: return false
        val main =
            Git
                .paths(root, "worktree", "list", "--porcelain", "-z")
                ?.firstOrNull()
                ?.removePrefix("worktree ")
                ?.let(Path::of)
        val folder =
            listOfNotNull(root, main)
                .map { it.resolve(path) }
                .firstOrNull { runCatching { Files.isSameFile(hooksDirectory, it) }.getOrDefault(false) }
        return folder != null && Files.isDirectory(folder)
    }
}
