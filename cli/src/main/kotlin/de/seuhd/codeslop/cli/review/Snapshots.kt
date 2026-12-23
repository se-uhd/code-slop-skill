package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files

/** Writes the working tree of [trees] as a tree, and the commits and refs that keep a reviewed tree from `git gc`. */
class Snapshots(
    trees: Trees
) {
    private val root = trees.root

    /**
     * A snapshot of the working tree: the [tree] of the tracked and staged files, the [untracked] files with their blob
     * hashes, and the [reviewed] tree, which also holds the untracked files. The briefs for a review of the working
     * tree give the [reviewed] tree.
     */
    data class Worktree(
        val tree: String,
        val untracked: Map<String, String>,
        val reviewed: String
    )

    /**
     * The [Worktree] of the tracked and staged files and of the untracked files that Git lists, except secret files.
     * A new index from HEAD has no stat data, so Git hashes every file again, even one that changed within a second.
     */
    fun worktree(): Worktree =
        withIndex { env ->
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
            Worktree(tree, untracked, if (untracked.isEmpty()) tree else writeTree(env))
        }

    /** A file to add to a tree: its path, its mode, such as `100644`, and the object ID of its content. */
    data class File(
        val path: String,
        val mode: String,
        val blob: String
    )

    /** The tree [tree] with [files] added, or null when Git fails, such as for a blob that `git gc` removed. */
    fun withFiles(
        tree: String,
        files: List<File>
    ): String? =
        withIndex { env ->
            val entries = files.joinToString("") { "${it.mode} ${it.blob}\t${it.path}\u0000" }
            Git.exec(root, listOf("read-tree", tree), env = env)
            Git.exec(root, listOf("update-index", "-z", "--index-info"), entries, env)
            Git.exec(root, listOf("write-tree"), env = env)?.takeIf { it.code == 0 }?.text
        }

    private fun <T> withIndex(action: (Map<String, String>) -> T): T {
        val index = Files.createTempFile("code-slop-index", "")
        try {
            Files.delete(index)
            return action(mapOf("GIT_INDEX_FILE" to index.toString()))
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

    /** Creates a commit of [tree] with [parents] outside every branch, for the ref of a review record to keep. */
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
        checkNotNull(Git.exec(root, listOf("update-ref", ref, commit), hooks = true)?.takeIf { it.code == 0 }) {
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
