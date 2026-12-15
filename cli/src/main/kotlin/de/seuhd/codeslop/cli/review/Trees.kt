package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/** Reads commits and trees of the repository at [root] for the review records and for `check-review`. */
class Trees(
    val root: Path
) {
    val emptyTree: String by lazy {
        Git.exec(root, listOf("hash-object", "-t", "tree", "--stdin"), input = "")?.text ?: EMPTY_SHA1
    }

    fun commit(revision: String): String? = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}")

    private val treeCache = mutableMapOf<String, String?>()
    private val entryCache = mutableMapOf<String, Map<String, String>>()

    fun tree(revision: String): String? =
        if (revision == emptyTree) {
            emptyTree
        } else {
            treeCache.getOrPut(revision) { Git.run(root, "rev-parse", "-q", "--verify", "$revision^{tree}") }
        }

    /** The parents of [commit], the first parent first. */
    fun parents(commit: String): List<String> =
        Git
            .run(root, "rev-list", "--parents", "-n", "1", commit)
            ?.split(' ')
            ?.drop(1)
            .orEmpty()

    /**
     * Whether [other] holds every file of [tree] unchanged and adds only files from [untracked] with the same content.
     * A commit of a reviewed working tree can add some of the untracked files that the review read.
     */
    fun matchesWithout(
        tree: String,
        other: String,
        untracked: Map<String, String>
    ): Boolean {
        val reviewed = entries(tree)
        val pushed = entries(other)
        if (reviewed.any { (path, entry) -> pushed[path] != entry }) return false
        return (pushed.keys - reviewed.keys).all { path -> pushed[path]?.substringAfterLast(' ') == untracked[path] }
    }

    fun exists(commit: String): Boolean = commit(commit) != null

    /** The subject line of [commit]. */
    fun subject(commit: String): String = Git.run(root, "log", "-1", "--format=%s", commit).orEmpty()

    /** The commits after [base] up to and including [head], oldest first. */
    fun commits(
        base: String,
        head: String
    ): List<String> {
        val bounds = if (base == emptyTree) listOf(head) else listOf(head, "^$base")
        return Git
            .run(root, *(listOf("rev-list", "--reverse", "--topo-order") + bounds).toTypedArray())
            ?.lines()
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }

    /** The tree that merging [ours] and [theirs] from [base] produces, or null on a conflict. */
    fun merged(
        base: String,
        ours: String,
        theirs: String
    ): String? =
        Git
            .exec(root, listOf("merge-tree", "--write-tree", "--merge-base", base, ours, theirs))
            ?.takeIf { it.code == 0 }
            ?.text
            ?.lineSequence()
            ?.firstOrNull()

    /** The entries of [tree] by path, each as mode, type, and object ID. */
    fun entries(tree: String): Map<String, String> =
        entryCache.getOrPut(tree) {
            Git
                .paths(root, "ls-tree", "-r", "-z", "--full-tree", tree)
                .orEmpty()
                .associate { entry -> entry.substringAfter('\t') to entry.substringBefore('\t') }
        }

    fun isAncestor(
        ancestor: String,
        commit: String
    ): Boolean = Git.exec(root, listOf("merge-base", "--is-ancestor", ancestor, commit))?.code == 0

    /** The diffs and the files of the commits. */
    val diffs: Diffs = Diffs(this)

    /** The working tree as a Git tree, and the commits and refs that keep a reviewed tree from `git gc`. */
    val snapshots: Snapshots = Snapshots(this)

    companion object {
        private const val EMPTY_SHA1 = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
    }
}
