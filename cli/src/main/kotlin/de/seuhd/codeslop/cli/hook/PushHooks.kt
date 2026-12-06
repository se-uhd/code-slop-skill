package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hook `pre-push` of a repository that requires review records (ADR 016). Git runs the vendored hook when it looks
 * for hooks in the directory of `[hook] git-hooks-path`. The hook and its copy `code-slop-pre-push` must also have the
 * content of the upstream commit of the branch. Without a hook there, the default branch of the remote of the push
 * counts. An edit or a commit of the agent thus cannot change the hook that checks the push.
 */
object PushHooks {
    private val HOOKS = listOf("pre-push", "code-slop-pre-push")

    /**
     * Why Git would not run the vendored hook `pre-push` for a push to [remote] in the directory [directory] of the
     * worktree [worktree], or null when it would. The directory can also be the Git directory.
     */
    fun problem(
        directory: Path,
        worktree: Path,
        config: Config,
        remote: String?
    ): String? {
        val path = GitHooks.directory(config).trimEnd('/')
        val used = Git.run(directory, "rev-parse", "--path-format=absolute", "--git-path", "hooks")
        return when {
            path.isEmpty() -> "[hook] git-hooks-path names no directory of the Git hooks"
            used == null -> "git names no directory of the hooks in $directory"
            !GitHooks.enabled(worktree, path, directory) -> "Git looks for the hooks in $used, not in $path"
            else -> content(directory, path, Path.of(used), remote)
        }
    }

    /**
     * The commit whose hook counts for a push to [remote] from [directory], or null without one. It is the upstream
     * commit of the branch on a remote, or the default branch of the remote, each only when it holds `<path>/pre-push`.
     */
    fun reference(
        directory: Path,
        path: String,
        remote: String?
    ): String? {
        // ADR-016 an upstream that is a local branch counts as none, since the agent can commit to it
        val tracked =
            Git
                .run(
                    directory,
                    "rev-parse",
                    "--symbolic-full-name",
                    "@{upstream}"
                )?.startsWith("refs/remotes/")
        val upstream = Git.run(directory, "rev-parse", "-q", "--verify", "@{upstream}")?.takeIf { tracked == true }
        val name = remoteName(directory, remote)
        val defaults = name?.let { listOf("$it/HEAD", "$it/main", "$it/master") }.orEmpty()
        return (listOfNotNull(upstream) + defaults.mapNotNull { ref -> commit(directory, "refs/remotes/$ref") })
            .firstOrNull { blob(directory, it, "$path/${HOOKS.first()}") != null }
    }

    private fun remoteName(
        directory: Path,
        remote: String?
    ): String? {
        val remotes =
            Git
                .run(directory, "remote")
                ?.lines()
                ?.filter { it.isNotBlank() }
                .orEmpty()
        val branch = Git.run(directory, "symbolic-ref", "-q", "--short", "HEAD")
        val configured =
            listOfNotNull(
                branch?.let { Git.run(directory, "config", "--get", "branch.$it.pushRemote") },
                Git.run(directory, "config", "--get", "remote.pushDefault"),
                branch?.let { Git.run(directory, "config", "--get", "branch.$it.remote") },
                "origin"
            ).firstOrNull { it in remotes }
        val byUrl =
            remotes.firstOrNull { name ->
                remote != null &&
                    Git.run(directory, "remote", "get-url", name) == remote
            }
        return if (remote == null) configured else remote.takeIf { it in remotes } ?: byUrl
    }

    private fun commit(
        directory: Path,
        ref: String
    ): String? = Git.run(directory, "rev-parse", "-q", "--verify", "$ref^{commit}")

    private fun content(
        directory: Path,
        path: String,
        used: Path,
        remote: String?
    ): String? {
        val reference = reference(directory, path, remote)
        val label = "the commit ${reference?.take(SHORT)} of the remote"
        return if (reference == null) {
            "neither the upstream commit nor the default branch of the remote of the push holds $path/pre-push"
        } else {
            HOOKS.firstNotNullOfOrNull { name ->
                differs(directory, reference, "$path/$name", used.resolve(name), label)
            }
        }
    }

    private fun differs(
        directory: Path,
        reference: String,
        path: String,
        file: Path,
        label: String
    ): String? {
        val expected = blob(directory, reference, path)
        return when {
            expected == null -> null

            !Files.isRegularFile(file) || !Files.isExecutable(file) -> "$path is missing or not executable"

            Git.run(
                directory,
                "hash-object",
                "--",
                file.toString()
            ) != expected -> "$path differs from the one of $label"

            else -> null
        }
    }

    private fun blob(
        worktree: Path,
        revision: String,
        path: String
    ): String? = Git.run(worktree, "rev-parse", "-q", "--verify", "$revision:$path")

    private const val SHORT = 12
}
