package de.seuhd.codeslop.cli.hook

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
    /** Returns advice to enable the hooks when the worktree [root] has them and Git does not run them, or no notes. */
    fun notes(
        root: Path,
        config: Config
    ): List<String> {
        val path = GitHooksPath.of(config)
        if (path.isEmpty() || !Files.isDirectory(root.resolve(path)) || enabled(root, path)) return emptyList()
        return listOf(
            "The Git hooks of this repository are off in this clone, so git does not check commit messages. " +
                "Enable them with git config core.hooksPath $path."
        )
    }

    /**
     * Whether Git, run in [from], uses the hooks in the folder [path] of the worktree [root] or of the main worktree.
     * [from] may also be the Git directory itself.
     */
    fun enabled(
        root: Path,
        path: String,
        from: Path = root
    ): Boolean = folder(root, path, from)?.let(Files::isDirectory) == true

    /**
     * The folder [path] of the worktree [root] or of the main worktree that Git, run in [from], uses for hooks, or null
     * when Git uses another folder. The folder can be missing, as in a worktree on a commit that is older than it.
     */
    fun folder(
        root: Path,
        path: String,
        from: Path = root
    ): Path? {
        val hooksDirectory =
            Git.run(from, "rev-parse", "--path-format=absolute", "--git-path", "hooks")?.let(Path::of) ?: return null
        val main =
            Git
                .paths(root, "worktree", "list", "--porcelain", "-z")
                ?.firstOrNull()
                ?.removePrefix("worktree ")
                ?.let(Path::of)
        return listOfNotNull(root, main).map { it.resolve(path) }.firstOrNull { same(hooksDirectory, it) }
    }

    // ADR-016 two paths name the same file when their ends that do not exist have the same names below the same
    // existing directory
    private fun same(
        first: Path,
        second: Path
    ): Boolean {
        val (one, other) = first.normalize() to second.normalize()
        return when {
            Files.exists(one) || Files.exists(other) -> runCatching { Files.isSameFile(one, other) }.getOrDefault(false)
            one.parent == null || other.parent == null -> one == other
            else -> one.fileName == other.fileName && same(one.parent, other.parent)
        }
    }
}
