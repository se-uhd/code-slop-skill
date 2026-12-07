package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitObjects
import java.nio.file.Path

/** The commits and the trees of the repository at [root] that the review records and the check read. */
class Trees(
    val root: Path
) {
    val emptyTree: String by lazy {
        Git.exec(root, listOf("hash-object", "-t", "tree", "--stdin"), input = "")?.text ?: EMPTY_SHA1
    }

    fun commit(revision: String): String? = Git.run(root, "rev-parse", "-q", "--verify", "$revision^{commit}")

    /** The commit of each of [revisions], or null for one that names no commit, with one Git process for all. */
    fun commits(revisions: Collection<String>): Map<String, String?> {
        val commits = GitObjects.named(root, revisions.map { "$it^{commit}" })
        return revisions.associateWith { commits["$it^{commit}"] }
    }

    private val treeCache = mutableMapOf<String, String?>()
    private val entryCache = mutableMapOf<String, Map<String, String>>()
    private val parentCache = mutableMapOf<String, List<String>>()

    fun tree(revision: String): String? =
        if (revision == emptyTree) {
            emptyTree
        } else {
            treeCache.getOrPut(revision) { Git.run(root, "rev-parse", "-q", "--verify", "$revision^{tree}") }
        }

    /**
     * Reads the parents and the tree of each of [commits] with one Git process each, so that [parents] and [tree] ask
     * Git nothing for them. A commit never changes, so the trees keep them by its full object ID.
     */
    fun load(commits: Collection<String>) {
        val ids = commits.filter { OBJECT.matches(it) }.distinct()
        val asked = ids.filter { it !in parentCache }
        val output =
            asked.takeIf { it.isNotEmpty() }?.let {
                Git.exec(root, listOf("rev-list", "--no-walk=unsorted", "--parents", "--stdin"), it.joinToString("\n"))
            }
        output?.takeIf { it.code == 0 }?.text?.lines()?.map { it.split(' ') }?.forEach {
            parentCache[it.first()] = it.drop(1)
        }
        val missing = ids.filter { treeCache[it] == null }
        val trees = GitObjects.named(root, missing.map { "$it^{tree}" })
        missing.forEach { commit -> trees["$commit^{tree}"]?.let { treeCache[commit] = it } }
    }

    /** The parents of [commit], the first parent first. */
    fun parents(commit: String): List<String> =
        parentCache[commit] ?: Git
            .run(root, "rev-list", "--parents", "-n", "1", commit)
            ?.split(' ')
            ?.drop(1)
            ?.also { if (OBJECT.matches(commit)) parentCache[commit] = it }
            .orEmpty()

    /**
     * Whether [other] holds the files of [tree] unchanged, and besides them only files of [untracked] with the same
     * content. The commit of a reviewed working tree can add some of the untracked files that the review read.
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

    /**
     * The first line of the message of each of [commits], with one Git process for all that it names by their full
     * object ID, and one more for each other revision, such as `HEAD`.
     */
    fun subjects(commits: Collection<String>): Map<String, String> {
        val asked = commits.distinct()
        val log = listOf("log", "--no-walk=unsorted", "--format=%H%x00%s") + asked
        val lines = asked.takeIf { it.isNotEmpty() }?.let { Git.run(root, *log.toTypedArray()) }
        val read = lines?.lines().orEmpty().associate { it.substringBefore('\u0000') to it.substringAfter('\u0000') }
        return commits.associateWith { read[it] ?: Git.run(root, "log", "-1", "--format=%s", it).orEmpty() }
    }

    /** The commits from [base] to [head] in the order of the history, oldest first, without [base]. */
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

    /** The tree of the merge of [ours] and [theirs] from [base], or null for a conflict. */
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

    /** The entries of [tree] by their path, as mode, type, and object. */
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

    /** The tree of the working tree, and the commits and refs that keep a reviewed tree. */
    val snapshots: Snapshots = Snapshots(this)

    companion object {
        private const val EMPTY_SHA1 = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
        private val OBJECT = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
    }
}
