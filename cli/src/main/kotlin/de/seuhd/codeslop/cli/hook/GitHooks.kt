package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.GitFacts
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Git hooks of a repository in the directory that `[hook] git-hooks-path` names relative to the root of a
 * worktree, `.githooks` by default. Git runs them in a worktree when the directory in which it looks for hooks is that
 * directory of the worktree or of the main worktree. `git rev-parse --git-path hooks` names that directory, whatever
 * form `core.hooksPath` gives it.
 */
object GitHooks {
    /** The advice to enable the hooks when the worktree [root] has them and Git does not run them, or no note. */
    fun notes(
        root: Path,
        config: Config
    ): List<String> {
        val path = directory(config)
        if (path.isEmpty() || !Files.isDirectory(root.resolve(path)) || enabled(root, path)) return emptyList()
        return listOf(
            "The Git hooks of this repository are off in this clone, so git does not check a message before the " +
                "commit. Enable them with git config core.hooksPath $path."
        )
    }

    /** The directory of the Git hooks, relative to the root of a worktree, that [config] names, or `.githooks`. */
    fun directory(config: Config): String = config.string("hook.git-hooks-path") ?: DEFAULT_DIRECTORY

    /**
     * Whether Git runs the hooks of the directory [path] of the worktree [root] or of the main worktree, for a command
     * that runs in the directory [from], such as the Git directory itself. [facts] are the Git facts of the decision.
     */
    fun enabled(
        root: Path,
        path: String,
        from: Path = root,
        facts: GitFacts = GitFacts()
    ): Boolean {
        val used = facts.hooksDir(from)?.let(Path::of) ?: return false
        val runs = { worktree: Path? ->
            val dir = worktree?.resolve(path)
            dir != null && Files.isDirectory(dir) && runCatching { Files.isSameFile(used, dir) }.getOrDefault(false)
        }
        return runs(root) || runs(facts.mainWorktree(root))
    }

    private const val DEFAULT_DIRECTORY = ".githooks"
}
