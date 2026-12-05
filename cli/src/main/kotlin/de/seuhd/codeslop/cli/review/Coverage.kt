package de.seuhd.codeslop.cli.review

/**
 * Which pushed commits the review records cover (ADR 016): those with a tree that the trees of the remote reach. A
 * reached node of a [RecordChain] reaches each later node that no finding blocks, and an exempt change the tree of its
 * commit. A node that only closed findings block counts when the tip of the push is covered. A rebase or a merge
 * reaches the tree that `git merge-tree` gives for the change of a chain from its first node, or of one reviewed
 * commit, onto a commit of the remote without a conflict. A commit with a tree that no review saw stays uncovered.
 */
class Coverage(
    private val trees: Trees,
    private val records: List<ReviewRecord>,
    private val exempt: (String, String) -> Boolean
) {
    /**
     * The coverage of a push: the uncovered commits, the open findings, the records, and the new bases. [fixed] names
     * each uncovered commit whose tree has findings that a later record closed, so that the push needs the fix as well.
     */
    data class Result(
        val uncovered: List<String>,
        val findings: Map<String, List<RecordFinding>>,
        val used: List<ReviewRecord>,
        val rebased: List<String>,
        val fixed: Map<String, List<RecordChain.Block>> = emptyMap()
    )

    private val chains: List<RecordChain> = chains()
    private val merges = mutableMapOf<List<String>, String?>()

    fun check(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>
    ): Result {
        val clean = reach(starts, bases, pushed, clean = true)
        val tip = pushed.lastOrNull()?.let { trees.tree(it) in clean.trees } == true
        val uncovered =
            pushed.filter { commit ->
                val tree = checkNotNull(trees.tree(commit))
                tree !in clean.trees && !(tip && tree in clean.deferred)
            }
        val open = if (uncovered.isEmpty()) clean else reach(starts, bases, pushed, clean = false)
        val blocked = uncovered.any { checkNotNull(trees.tree(it)) in open.trees }
        val findings = open.used.filter { blocked && it.blocking.isNotEmpty() }.associate { it.id to it.blocking }
        val fixed =
            uncovered.mapNotNull { commit -> clean.deferred[trees.tree(commit)]?.let { commit to it } }.toMap()
        return Result(uncovered, findings, clean.used.flatMap { it.records }.distinct(), clean.rebased, fixed)
    }

    private class Reached(
        val trees: MutableSet<String>,
        val used: MutableSet<RecordChain> = linkedSetOf(),
        val rebased: MutableList<String> = mutableListOf(),
        val deferred: MutableMap<String, List<RecordChain.Block>> = linkedMapOf()
    )

    private fun reach(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>,
        clean: Boolean
    ): Reached {
        val reached = Reached(starts.toMutableSet())
        val pushedTrees = pushed.associateWith { checkNotNull(trees.tree(it)) }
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
        var changed = false
        for (index in (first + 1) until chain.nodes.size) {
            val matched = pushed.filter { chain.matches(index, it) } + chain.nodes[index].tree
            val blocks = if (clean) chain.blocks(index) else emptyList()
            if (blocks.isNotEmpty()) {
                if (blocks.none { it.open }) matched.forEach { reached.deferred.putIfAbsent(it, blocks) }
            } else if (reached.trees.addAll(matched)) {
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
                .mapNotNull { rebase -> merged(rebase)?.takeIf { it in missing }?.let { rebase to it } }
                .firstOrNull { (rebase, tree) -> rebase.blocks.isEmpty() || tree !in reached.deferred }
        hit?.let { (rebase, tree) ->
            if (rebase.blocks.isEmpty()) {
                reached.trees += tree
                reached.used += rebase.chain
                reached.rebased += rebase.base
            } else {
                reached.deferred[tree] = rebase.blocks
            }
        }
        return hit != null
    }

    private fun merged(rebase: Rebase): String? =
        merges.getOrPut(listOf(rebase.from, rebase.base, rebase.head)) {
            trees.merged(rebase.from, rebase.base, rebase.head)
        }

    private class Rebase(
        val chain: RecordChain,
        val base: String,
        val from: String,
        val head: String,
        val blocks: List<RecordChain.Block>
    )

    private fun candidates(
        bases: List<String>,
        clean: Boolean
    ): Sequence<Rebase> =
        chains.asSequence().flatMap { chain ->
            (1 until chain.nodes.size).asSequence().flatMap { index ->
                val blocks = if (clean) chain.blocks(index) else emptyList()
                val head = chain.nodes[index].commit?.takeIf { blocks.none { it.open } }
                val froms = listOfNotNull(chain.nodes[0].commit, chain.nodes[index - 1].commit).distinct()
                froms.asSequence().flatMap { from ->
                    bases.asSequence().mapNotNull { base -> head?.let { Rebase(chain, base, from, it, blocks) } }
                }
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
