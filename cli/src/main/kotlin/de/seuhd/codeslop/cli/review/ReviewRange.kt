package de.seuhd.codeslop.cli.review

/**
 * The range of a review: its base or `empty`, and its head or `worktree`. A review of the working tree takes the tree
 * of the tracked and staged files, plus the untracked files. The ref of the record keeps a commit of that tree on top
 * of HEAD, and the briefs give the tree that includes the untracked files.
 */
class ReviewRange(
    private val trees: Trees,
    base: String,
    head: String
) {
    /** The base, or null when it is not a commit. */
    val base: Node? =
        if (base == EMPTY || base == trees.emptyTree) {
            Node(null, trees.emptyTree)
        } else {
            trees.commit(base)?.let { Node(it, checkNotNull(trees.tree(it))) }
        }

    /** Whether the head is the working tree. */
    val worktree: Boolean = head == WORKTREE

    private val last: String? = trees.commit(if (worktree) "HEAD" else head)

    private val snapshot = if (worktree) trees.snapshots.worktree() else null

    /** The object IDs of the untracked files in a review of the working tree, by path. */
    val untracked: Map<String, String> = snapshot?.untracked.orEmpty()

    /** The head, or null when it is not a commit. */
    val head: Node? =
        if (snapshot != null) {
            Node(trees.snapshots.commitOf(snapshot.tree, listOfNotNull(last), MESSAGE), snapshot.tree)
        } else {
            last?.let { Node(it, checkNotNull(trees.tree(it))) }
        }

    /**
     * The target of the review that `show-review-plan` prints: the head commit, the tree of the working tree with its
     * untracked files, or null when the head is not a commit.
     */
    val target: String? = snapshot?.reviewed ?: last

    companion object {
        /** The value of `--head` for a review of the working tree, and of `--base` for a review from the empty tree. */
        const val WORKTREE = "worktree"
        const val EMPTY = "empty"
        private const val MESSAGE = "code-slop: the reviewed working tree"
    }
}
