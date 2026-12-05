package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files

/** The tree of the working tree of [trees], and the commits and the refs that keep a reviewed tree from `git gc`. */
class Snapshots(
    trees: Trees
) {
    private val root = trees.root

    /**
     * The tree of the tracked and the staged files of the working tree, and the untracked files beside it. The briefs
     * of a review of the working tree name the [reviewed] tree, which holds the untracked files as well.
     */
    data class Worktree(
        val tree: String,
        val untracked: Map<String, String>,
        val reviewed: String
    )

    /**
     * The tree of the tracked and the staged files of the working tree, and the untracked files that Git lists without
     * the secret files. A new index from HEAD has no stat data, so Git hashes each file again, also one that changed
     * within a second.
     */
    fun worktree(): Worktree {
        val index = Files.createTempFile("code-slop-index", "")
        try {
            Files.delete(index)
            val env = mapOf("GIT_INDEX_FILE" to index.toString())
            Git.exec(root, listOf("read-tree", "HEAD"), env = env)
            Git.exec(root, listOf("add", "-u"), env = env)
            val staged = Git.paths(root, "diff", "--cached", "--name-only", "--diff-filter=A", "-z").orEmpty()
            val present = staged.filter { Files.exists(root.resolve(it)) }
            if (present.isNotEmpty()) Git.exec(root, listOf("add", "--") + present, env = env)
            val tree = writeTree(env)
            val untracked = untracked()
            if (untracked.isNotEmpty()) {
                val paths = untracked.keys.joinToString("\u0000", postfix = "\u0000")
                Git.exec(root, listOf("add", "--pathspec-from-file=-", "--pathspec-file-nul"), paths, env)
            }
            return Worktree(tree, untracked, if (untracked.isEmpty()) tree else writeTree(env))
        } finally {
            Files.deleteIfExists(index)
        }
    }

    private fun writeTree(env: Map<String, String>): String {
        val tree = Git.exec(root, listOf("write-tree"), env = env)?.takeIf { it.code == 0 }?.text
        return checkNotNull(tree) { "git write-tree failed in $root" }
    }

    private fun untracked(): Map<String, String> {
        val paths = Git.paths(root, "ls-files", "-z", "--others", "--exclude-standard").orEmpty().filterNot(::secret)
        if (paths.isEmpty()) return emptyMap()
        val hashes = Git.exec(root, listOf("hash-object", "--stdin-paths"), input = paths.joinToString("\n"))
        return paths.zip(hashes?.text?.lines().orEmpty()).toMap()
    }

    /** A commit of [tree] with [parents] that no branch holds, which a ref of a review record keeps. */
    fun commitOf(
        tree: String,
        parents: List<String>,
        message: String
    ): String {
        val args =
            buildList {
                addAll(listOf("commit-tree", tree))
                addAll(parents.flatMap { listOf("-p", it) })
                addAll(listOf("-m", message))
            }
        val output = Git.exec(root, args, env = IDENTITY)?.takeIf { it.code == 0 }?.text
        return checkNotNull(output) { "git commit-tree failed in $root" }
    }

    fun updateRef(
        ref: String,
        commit: String
    ) {
        checkNotNull(Git.exec(root, listOf("update-ref", ref, commit))?.takeIf { it.code == 0 }) {
            "git update-ref $ref failed in $root"
        }
    }

    private companion object {
        private val IDENTITY =
            mapOf(
                "GIT_AUTHOR_NAME" to "code-slop",
                "GIT_AUTHOR_EMAIL" to "code-slop@localhost",
                "GIT_COMMITTER_NAME" to "code-slop",
                "GIT_COMMITTER_EMAIL" to "code-slop@localhost"
            )

        private val SECRETS =
            listOf(".env", ".env.*", "*.pem", "*.key", "*.p12", "id_*", ".netrc", "*secret*", "*credential*")
                .map(::Glob)

        private fun secret(path: String): Boolean = SECRETS.any { it.matches(path) }
    }
}
