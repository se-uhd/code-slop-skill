package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitFacts
import de.seuhd.codeslop.cli.util.GitObjects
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
     * worktree [worktree], or null when it would. The directory can also be the Git directory. [facts] are the facts of
     * Git of the decision.
     */
    fun problem(
        directory: Path,
        worktree: Path,
        config: Config,
        remote: String?,
        facts: GitFacts = GitFacts()
    ): String? {
        val path = GitHooks.directory(config).trimEnd('/')
        val used = facts.hooksDir(directory)
        return when {
            path.isEmpty() -> "[hook] git-hooks-path names no directory of the Git hooks"
            used == null -> "git names no directory of the hooks in $directory"
            !GitHooks.enabled(worktree, path, directory, facts) -> "Git looks for the hooks in $used, not in $path"
            else -> content(directory, path, Path.of(used), remote, facts)
        }
    }

    /**
     * The commit whose hook counts for a push to [remote] from [directory], or null without one. It is the upstream
     * commit of the branch on a remote, or the default branch of the remote, each only when it holds `<path>/pre-push`.
     */
    fun reference(
        directory: Path,
        path: String,
        remote: String?,
        facts: GitFacts = GitFacts()
    ): String? = references(directory, path, remote, facts).first

    private fun references(
        directory: Path,
        path: String,
        remote: String?,
        facts: GitFacts
    ): Pair<String?, Map<String, String?>> {
        // ADR-016 an upstream that is a local branch counts as none, since the agent can commit to it
        val tracked = Git.run(directory, "rev-parse", "--symbolic-full-name", "@{upstream}")
        val commits = remoteCommits(directory)
        val upstream = tracked?.takeIf { it.startsWith("refs/remotes/") }?.let { commits[it]?.first }
        val name = remoteName(directory, remote, facts)
        val defaults = name?.let { listOf("$it/HEAD", "$it/main", "$it/master") }.orEmpty()
        val candidates = listOfNotNull(upstream) + defaults.mapNotNull { ref -> commits["refs/remotes/$ref"]?.second }
        val blobs = GitObjects.named(directory, candidates.flatMap { commit -> HOOKS.map { "$commit:$path/$it" } })
        return candidates.firstOrNull { blobs["$it:$path/${HOOKS.first()}"] != null } to blobs
    }

    private fun remoteCommits(directory: Path): Map<String, Pair<String, String?>> =
        Git
            .run(directory, "for-each-ref", "--format=$REF_FORMAT", "refs/remotes/")
            ?.lines()
            .orEmpty()
            .map { it.split('\u0000') }
            .filter { it.size == REF_FIELDS }
            .associate { fields ->
                val (ref, objectName, type) = fields
                val commit =
                    when {
                        type == COMMIT -> objectName
                        fields[PEELED_TYPE] == COMMIT -> fields[PEELED]
                        else -> null
                    }
                ref to (objectName to commit)
            }

    private fun remoteName(
        directory: Path,
        remote: String?,
        facts: GitFacts
    ): String? {
        val config = facts.config(directory)
        val remotes = config.remotes
        return when {
            remote == null -> {
                val branch = Git.run(directory, "symbolic-ref", "-q", "--short", "HEAD")
                listOfNotNull(
                    branch?.let { config.get("branch.$it.pushRemote") },
                    config.get("remote.pushDefault"),
                    branch?.let { config.get("branch.$it.remote") },
                    "origin"
                ).firstOrNull { it in remotes }
            }

            remote in remotes -> {
                remote
            }

            else -> {
                facts.remotes(directory).named(remote)
            }
        }
    }

    private fun content(
        directory: Path,
        path: String,
        used: Path,
        remote: String?,
        facts: GitFacts
    ): String? {
        val (reference, blobs) = references(directory, path, remote, facts)
        val label = "the commit ${reference?.take(SHORT)} of the remote"
        if (reference == null) {
            return "neither the upstream commit nor the default branch of the remote of the push holds $path/pre-push"
        }
        val expected = HOOKS.associateWith { blobs["$reference:$path/$it"] }
        val files = HOOKS.associateWith { used.resolve(it) }
        val hooks = HOOKS.filter { expected[it] != null }.map(files::getValue)
        val readable = hooks.filter { Files.isRegularFile(it) && Files.isExecutable(it) && Files.isReadable(it) }
        val hashes = GitObjects.hashes(directory, readable)
        return HOOKS.firstNotNullOfOrNull { name ->
            val file = files.getValue(name)
            when {
                expected[name] == null -> null
                !Files.isRegularFile(file) || !Files.isExecutable(file) -> "$path/$name is missing or not executable"
                hashes[file] != expected[name] -> "$path/$name differs from the one of $label"
                else -> null
            }
        }
    }

    private const val SHORT = 12
    private const val COMMIT = "commit"
    private const val REF_FIELDS = 5
    private const val PEELED = 3
    private const val PEELED_TYPE = 4
    private const val REF_FORMAT = "%(refname)%00%(objectname)%00%(objecttype)%00%(*objectname)%00%(*objecttype)"
}
