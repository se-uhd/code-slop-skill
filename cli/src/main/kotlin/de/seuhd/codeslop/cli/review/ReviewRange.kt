package de.seuhd.codeslop.cli.review

/**
 * The range of a review: its base or `empty`, its head or `worktree`, and the nodes from the base to the head. A
 * review of the working tree takes the tree of the tracked and the staged files, and the untracked files beside it.
 * The ref of the record keeps a commit of that tree on HEAD, and the briefs name the tree with the untracked files.
 */
class ReviewRange(
    private val trees: Trees,
    base: String,
    head: String
) {
    /** The base, or null when it is no commit. */
    val base: Node? =
        if (base == EMPTY || base == trees.emptyTree) {
            Node(null, trees.emptyTree)
        } else {
            trees.commit(base)?.let { Node(it, checkNotNull(trees.tree(it))) }
        }

    /** Whether the head is the working tree. */
    val worktree: Boolean = head == WORKTREE

    /** The last commit of the range: the head, or HEAD below the working tree. */
    val last: String? = trees.commit(if (worktree) "HEAD" else head)

    private val snapshot = if (worktree) trees.snapshots.worktree() else null

    /** The untracked files of a review of the working tree, by their path, with their object ID. */
    val untracked: Map<String, String> = snapshot?.untracked.orEmpty()

    /** The head, or null when it is no commit. */
    val head: Node? =
        if (snapshot != null) {
            Node(trees.snapshots.commitOf(snapshot.tree, listOfNotNull(last), MESSAGE), snapshot.tree)
        } else {
            last?.let { Node(it, checkNotNull(trees.tree(it))) }
        }

    /** The base, each commit of the range, and the working tree. */
    fun nodes(): List<Node> {
        val start = checkNotNull(base)
        val commits = last?.let { trees.commits(start.commit ?: trees.emptyTree, it) }.orEmpty()
        return buildList {
            add(start)
            addAll(commits.map { Node(it, checkNotNull(trees.tree(it))) })
            addAll(listOfNotNull(head.takeIf { worktree }))
        }
    }

    /**
     * The target that the line of the run of a brief names: the head commit, or the tree of the working tree with its
     * untracked files, or null when the head is no commit.
     */
    val target: String? = snapshot?.reviewed ?: last

    /** The run [id] of this range, as the line of the run of each brief of the review names it. */
    fun run(id: String): Briefs.Run = Briefs.Run(id, base?.commit ?: EMPTY, checkNotNull(target))

    companion object {
        /** The value of `--head` for a review of the working tree, and of `--base` for a review from the empty tree. */
        const val WORKTREE = "worktree"
        const val EMPTY = "empty"
        private const val MESSAGE = "code-slop: the reviewed working tree"
    }
}
