package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files

/** Writes the working tree of [trees] as a tree, and the commits and refs that keep a reviewed tree from `git gc`. */
class Snapshots(
    private val trees: Trees
) {
    private val root by lazy { Git.toplevel(trees.root) ?: trees.root }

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
     * The [Worktree] of the tracked and staged files and of the untracked files, except secret files and repositories.
     * A copy of the index without its stat data makes Git hash every file again, even one that changed within a second.
     * Throws an [IllegalStateException] with the message of Git when Git cannot add a file.
     */
    fun worktree(): Worktree =
        withIndex { env ->
            val index = output(emptyMap(), listOf("ls-files", "-s", "-z")).bytes
            output(env, listOf("update-index", "-z", "--index-info"), index)
            git(env, listOf("add", "-u"))
            val files = listOf("--pathspec-from-file=-", "--pathspec-file-nul")
            val changed = output(env, listOf("diff", "--name-only", "--diff-filter=MTU", "-z")).bytes
            val update = listOf("-c", "core.sparseCheckout=false", "add", "-u") + files
            if (changed.isNotEmpty()) output(env, update, changed)
            val tree = git(env, listOf("write-tree"))
            val others = git(emptyMap(), listOf("ls-files", "-z", "--others", "--exclude-standard")).split('\u0000')
            val add = listOf("add", "-f", "--sparse") + files
            git(env, add, others.filterNot { it.endsWith('/') || secret(it) }.joinToString("\u0000"))
            val reviewed = git(env, listOf("write-tree"))
            val untracked = trees.entries(reviewed) - trees.entries(tree).keys
            Worktree(tree, untracked.mapValues { it.value.substringAfterLast(' ') }, reviewed)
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
            Git.exec(root, listOf("update-index", "-z", "--index-info"), entries.toByteArray(), env)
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

    private fun git(
        env: Map<String, String>,
        args: List<String>,
        input: String = ""
    ): String = output(env, args, input.toByteArray()).text

    private fun output(
        env: Map<String, String>,
        args: List<String>,
        input: ByteArray? = null
    ): Git.Output {
        val output = Git.exec(root, args, input, env)
        check(output?.code == 0) {
            "git ${args.joinToString(" ")} failed in $root: ${output?.error?.lines()?.joinToString("; ")}"
        }
        return output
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

        private const val SHELL = "shell"
        private val SECRETS = listOf(".env", ".env.*", "*.pem", "*.key", "*.p12", "id_*", ".netrc").map(::Glob)
        private val SECRET_WORDS = listOf("*secret*", "*credential*").map(::Glob)

        private fun secret(path: String): Boolean =
            SECRETS.any { it.matches(path) } || (SECRET_WORDS.any { it.matches(path) } && !source(path))

        private fun source(path: String): Boolean {
            val language = Languages.of(path) { null }
            val code = language != null && language.testPatterns.isNotEmpty() && language.id != SHELL
            return code || MarkdownFiles.markdown(path)
        }
    }
}
