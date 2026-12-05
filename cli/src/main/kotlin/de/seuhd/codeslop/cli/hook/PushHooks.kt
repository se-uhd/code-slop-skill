package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hook `pre-push` of a repository that requires review records (ADR 016). Git runs the vendored hook when it looks
 * for hooks in the directory of `[hook] git-hooks-path`. The hook and its copy `code-slop-pre-push` must also have the
 * content of the upstream commit of the branch, or of HEAD when the upstream commit has no hook. An edit or a commit of
 * the agent thus cannot change the hook that checks the push.
 */
object PushHooks {
    private val HOOKS = listOf("pre-push", "code-slop-pre-push")

    /** Why Git would not run the vendored hook `pre-push` in the worktree [worktree], or null when it would. */
    fun problem(
        worktree: Path,
        config: Config
    ): String? {
        val path = GitHooks.directory(config).trimEnd('/')
        val used = Git.run(worktree, "rev-parse", "--path-format=absolute", "--git-path", "hooks")
        return when {
            path.isEmpty() -> "[hook] git-hooks-path names no directory of the Git hooks"
            used == null -> "git names no directory of the hooks in $worktree"
            !GitHooks.enabled(worktree, path) -> "Git looks for the hooks in $used, not in $path"
            else -> content(worktree, path, Path.of(used))
        }
    }

    private fun content(
        worktree: Path,
        path: String,
        used: Path
    ): String? {
        val upstream = Git.run(worktree, "rev-parse", "-q", "--verify", "@{upstream}")
        val reference = upstream?.takeIf { blob(worktree, it, "$path/${HOOKS.first()}") != null } ?: "HEAD"
        val label = if (reference == "HEAD") "HEAD" else "the upstream commit ${reference.take(SHORT)}"
        return HOOKS.firstNotNullOfOrNull { name ->
            val expected = blob(worktree, reference, "$path/$name")
            val file = used.resolve(name)
            when {
                expected == null && name == HOOKS.first() -> {
                    "$label has no $path/$name"
                }

                expected == null -> {
                    null
                }

                !Files.isRegularFile(file) || !Files.isExecutable(file) -> {
                    "$path/$name is missing or not executable"
                }

                Git.run(worktree, "hash-object", "--", file.toString()) != expected -> {
                    "$path/$name differs from the one of $label"
                }

                else -> {
                    null
                }
            }
        }
    }

    private fun blob(
        worktree: Path,
        revision: String,
        path: String
    ): String? = Git.run(worktree, "rev-parse", "-q", "--verify", "$revision:$path")

    private const val SHORT = 12
}
