package de.seuhd.codeslop.cli.review

/**
 * Which pushed commits the review records cover (ADR 016): those with a tree that the trees of the remote reach. A
 * reached node of a [RecordChain] reaches each later node below its first open finding, and an exempt change the tree
 * of its commit. A rebase or a merge reaches the tree that `git merge-tree` gives for the change of a chain from its
 * first node, or of one reviewed commit, onto a commit of the remote without a conflict. A commit with a tree that no
 * review saw stays uncovered.
 */
class Coverage(
    private val trees: Trees,
    private val records: List<ReviewRecord>,
    private val exempt: (String, String) -> Boolean
) {
    /** The coverage of a push: the uncovered commits, the open findings, the records, and the new bases. */
    data class Result(
        val uncovered: List<String>,
        val findings: Map<String, List<RecordFinding>>,
        val used: List<ReviewRecord>,
        val rebased: List<String>
    )

    private val chains: List<RecordChain> = chains()

    fun check(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>
    ): Result {
        val clean = reach(starts, bases, pushed, clean = true)
        val uncovered = pushed.filter { trees.tree(it)!! !in clean.trees }
        val open = if (uncovered.isEmpty()) clean else reach(starts, bases, pushed, clean = false)
        val blocked = uncovered.any { trees.tree(it)!! in open.trees }
        val findings = open.used.filter { blocked && it.blocking.isNotEmpty() }.associate { it.id to it.blocking }
        return Result(uncovered, findings, clean.used.flatMap { it.records }.distinct(), clean.rebased)
    }

    private class Reached(
        val trees: MutableSet<String>,
        val used: MutableSet<RecordChain> = linkedSetOf(),
        val rebased: MutableList<String> = mutableListOf()
    )

    private fun reach(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>,
        clean: Boolean
    ): Reached {
        val reached = Reached(starts.toMutableSet())
        val pushedTrees = pushed.associateWith { trees.tree(it)!! }
        var changed = true
        while (changed) {
            changed = false
            for (chain in chains) changed = nodes(chain, reached, pushedTrees.values, clean) || changed
            for (commit in pushed) changed = exempted(commit, reached) || changed
            if (!changed) {
                changed =
                    rebased(bases + pushed.filter { pushedTrees[it] in reached.trees }, reached, pushedTrees, clean)
            }
        }
        return reached
    }

    private fun nodes(
        chain: RecordChain,
        reached: Reached,
        pushed: Collection<String>,
        clean: Boolean
    ): Boolean {
        val first =
            chain.nodes.indices.firstOrNull { index -> reached.trees.any { chain.matches(index, it) } } ?: return false
        val end = if (clean) chain.blocked else chain.nodes.size
        var changed = false
        for (index in (first + 1) until end) {
            val tree = chain.nodes[index].tree
            val matched = pushed.filter { chain.matches(index, it) } + tree
            if (reached.trees.addAll(matched)) {
                changed = true
                reached.used += chain
            }
        }
        return changed
    }

    private fun exempted(
        commit: String,
        reached: Reached
    ): Boolean {
        val tree = checkNotNull(trees.tree(commit))
        val parent =
            if (tree in reached.trees) null else trees.parents(commit).firstOrNull { trees.tree(it) in reached.trees }
        return parent != null && exempt(parent, commit) && reached.trees.add(tree)
    }

    private fun rebased(
        bases: List<String>,
        reached: Reached,
        pushed: Map<String, String>,
        clean: Boolean
    ): Boolean {
        val missing = pushed.values.toSet() - reached.trees
        val hit =
            candidates(bases, clean)
                .takeIf { missing.isNotEmpty() }
                .orEmpty()
                .mapNotNull { rebase -> trees.merged(rebase.from, rebase.base, rebase.head)?.let { rebase to it } }
                .firstOrNull { (_, tree) -> tree in missing }
        hit?.let { (rebase, tree) ->
            reached.trees += tree
            reached.used += rebase.chain
            reached.rebased += rebase.base
        }
        return hit != null
    }

    private data class Rebase(
        val chain: RecordChain,
        val base: String,
        val from: String,
        val head: String
    )

    private fun candidates(
        bases: List<String>,
        clean: Boolean
    ): Sequence<Rebase> =
        chains.asSequence().flatMap { chain ->
            steps(chain, clean).asSequence().flatMap { (from, head) -> bases.map { Rebase(chain, it, from, head) } }
        }

    private fun steps(
        chain: RecordChain,
        clean: Boolean
    ): List<Pair<String, String>> {
        val commits = chain.nodes.map { it.commit }
        val end = if (clean) chain.blocked else chain.nodes.size
        return (1 until end).flatMap { index ->
            val head = commits[index]
            listOfNotNull(commits[0], commits[index - 1]).distinct().mapNotNull { from -> head?.let { from to it } }
        }
    }

    private fun chains(): List<RecordChain> {
        val byId = records.associateBy { it.id }
        val next = records.filter { it.previous != null }.groupBy { it.previous!! }
        val roots = records.filter { it.previous == null || it.previous !in byId }
        return roots.flatMap { root -> paths(root, next).map { RecordChain(it, trees) } }
    }

    private fun paths(
        record: ReviewRecord,
        next: Map<String, List<ReviewRecord>>
    ): List<List<ReviewRecord>> {
        val following = next[record.id].orEmpty()
        return if (following.isEmpty()) {
            listOf(listOf(record))
        } else {
            following.flatMap {
                paths(it, next).map { path ->
                    listOf(record) +
                        path
                }
            }
        }
    }
}
