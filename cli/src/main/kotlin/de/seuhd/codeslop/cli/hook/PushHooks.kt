package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.vendored.Layout
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks that Git runs the vendored `pre-push` hook of a repository that requires review records (ADR 016). Git must
 * look for hooks in the folder of `[hook] git-hooks-path`. `pre-push`, its copy `code-slop-pre-push`, and the runner
 * that the hook runs must match the upstream commit of the branch, or the default branch of the push remote when the
 * upstream has no hook. An agent therefore cannot change the hook that checks its push with an edit or a commit.
 */
object PushHooks {
    private val HOOKS = listOf("pre-push", "code-slop-pre-push")

    /**
     * Returns why Git would not run the vendored `pre-push` hook for a push to [remote] from [directory] in
     * [worktree], or null when it would. [directory] can also be the Git directory.
     */
    fun problem(
        directory: Path,
        worktree: Path,
        config: Config,
        remote: String?
    ): String? {
        val path = GitHooksPath.of(config).trimEnd('/')
        val hooksDirectory = Git.run(directory, "rev-parse", "--path-format=absolute", "--git-path", "hooks")
        // ADR-016 Git uses the folder but finds no hook there in a worktree on a commit that is older than the folder
        val folder = if (path.isEmpty()) null else GitHooks.folder(worktree, path, directory)
        return when {
            path.isEmpty() -> "[hook] git-hooks-path does not hold a hooks folder"
            hooksDirectory == null -> "git rev-parse --git-path hooks failed in $directory"
            folder == null -> "Git looks for the hooks in $hooksDirectory, not in $path"
            !Files.isDirectory(folder) -> "$path/${HOOKS.first()} is missing in $worktree"
            else -> content(directory, path, files(path, Path.of(hooksDirectory), worktree, config), remote)
        }
    }

    /**
     * Returns the commit with the hook that counts for a push to [remote] from [directory], or null. That is the first
     * with `<path>/pre-push` of the upstream commit on a remote and the default branch of the remote
     * ([RemoteCommits.default]).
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
        val default = name?.let { RemoteCommits.default(RemoteCommits.tracking(directory, it)) }
        return listOfNotNull(upstream, default).firstOrNull { blob(directory, it, "$path/${HOOKS.first()}") != null }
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

    // ADR-016 the hooks in the folder [hooksDirectory], and the runner of the layout in [worktree], which the vendored
    // pre-push runs, each with its path in a commit. In a checkout of code-slop, .githooks/pre-push itself stops while
    // its runner differs from HEAD
    private fun files(
        path: String,
        hooksDirectory: Path,
        worktree: Path,
        config: Config
    ): List<Pair<String, Path>> {
        val runner = Layout(config.table("vendor"), Resources.bundled(), "").runner
        return HOOKS.map { "$path/$it" to hooksDirectory.resolve(it) } +
            listOfNotNull(runner).map { it to worktree.resolve(it) }
    }

    private fun content(
        directory: Path,
        path: String,
        files: List<Pair<String, Path>>,
        remote: String?
    ): String? {
        val reference = reference(directory, path, remote)
        val label = "the commit ${reference?.take(SHORT)} of the remote"
        return if (reference == null) {
            "neither the upstream commit nor the default branch of the push remote has $path/pre-push"
        } else {
            files.firstNotNullOfOrNull { (name, file) -> differs(directory, reference, name, file, label) }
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
            ) != expected -> "$path differs from the version in $label"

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
