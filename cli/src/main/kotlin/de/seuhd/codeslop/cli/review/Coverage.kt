package de.seuhd.codeslop.cli.review

/**
 * Which pushed commits the review records cover (ADR 016): those with a tree that the trees of the remote reach. A
 * reached node of a [RecordChain] reaches each later node that no finding blocks, and an exempt change the tree of its
 * commit. A tree with an open finding stays uncovered for every record until a verification pass of its record closes
 * the finding. A node that only closed findings block counts when the tip of the push is covered and the push holds the
 * head of the record that closed them. A rebase or a merge reaches the tree that `git merge-tree` gives for the change
 * of a chain onto a commit of the remote without a conflict.
 */
class Coverage(
    private val trees: Trees,
    private val records: List<ReviewRecord>,
    private val exempt: (String, String) -> Boolean
) {
    /**
     * The coverage of a push: the uncovered commits, the open findings of their trees by the last record of their
     * chain, the records, and the new bases. [blocked] names the uncovered commits with an open finding, and [fixed]
     * each other one whose findings a later record closed, so that the push needs the commit of the fix as well.
     */
    data class Result(
        val uncovered: List<String>,
        val findings: Map<String, List<RecordFinding>>,
        val used: List<ReviewRecord>,
        val rebased: List<String>,
        val blocked: Set<String> = emptySet(),
        val fixed: Map<String, List<RecordChain.Block>> = emptyMap()
    )

    private class Open(
        val chain: RecordChain,
        val block: RecordChain.Block
    )

    private class Deferred(
        val chain: RecordChain,
        val blocks: List<RecordChain.Block>
    )

    private val chains: List<RecordChain> = RecordChain.of(records, trees)
    private val merges = mutableMapOf<List<String>, String?>()
    private val open: Map<String, List<Open>> = open()

    fun check(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>
    ): Result {
        val clean = reach(starts, bases, pushed)
        val tip = pushed.lastOrNull()?.let { trees.tree(it) in clean.trees } == true
        val ancestors = starts + pushed.mapNotNull(trees::tree)
        val uncovered =
            pushed.filter { commit ->
                val tree = checkNotNull(trees.tree(commit))
                tree !in clean.trees && !(tip && clean.deferred[tree]?.all { it.fixedIn(ancestors, clean) } == true)
            }
        val findings =
            uncovered
                .flatMap { open[trees.tree(it)].orEmpty() }
                .groupBy({ it.chain.id }, { it.block.finding })
                .mapValues { (_, findings) -> findings.distinct() }
        val blocked = uncovered.filter { open[trees.tree(it)] != null }.toSet()
        val fixed =
            (uncovered - blocked)
                .mapNotNull { commit ->
                    clean.deferred[trees.tree(commit)]?.let { commit to it.flatMap(Deferred::blocks).distinct() }
                }.toMap()
        val used = clean.used.flatMap { it.records }.distinct()
        return Result(uncovered, findings, used, clean.rebased, blocked, fixed)
    }

    private class Reached(
        val trees: MutableSet<String>,
        val used: MutableSet<RecordChain> = linkedSetOf(),
        val rebased: MutableList<String> = mutableListOf(),
        val deferred: MutableMap<String, List<Deferred>> = linkedMapOf(),
        val origins: MutableMap<String, Pair<RecordChain, Int>> = linkedMapOf()
    )

    private fun Deferred.fixedIn(
        ancestors: Set<String>,
        reached: Reached
    ): Boolean =
        blocks.all { block ->
            ancestors.any { tree -> chain.matches(block.until, tree) || reached.origins[tree] == chain to block.until }
        }

    private fun reach(
        starts: Set<String>,
        bases: List<String>,
        pushed: List<String>
    ): Reached {
        val reached = Reached(starts.toMutableSet())
        val pushedTrees = pushed.associateWith { checkNotNull(trees.tree(it)) }
        var changed = true
        while (changed) {
            changed = false
            for (chain in chains) changed = nodes(chain, reached, pushedTrees.values) || changed
            for (commit in pushed) changed = exempted(commit, reached) || changed
            if (!changed) {
                changed = rebased(bases + pushed.filter { pushedTrees[it] in reached.trees }, reached, pushedTrees)
            }
        }
        return reached
    }

    private fun nodes(
        chain: RecordChain,
        reached: Reached,
        pushed: Collection<String>
    ): Boolean {
        val first =
            chain.nodes.indices.firstOrNull { index -> reached.trees.any { chain.matches(index, it) } } ?: return false
        var changed = false
        for (index in (first + 1) until chain.nodes.size) {
            val matched = pushed.filter { chain.matches(index, it) } + chain.nodes[index].tree
            val blocks = chain.blocks(index)
            if (blocks.isNotEmpty() || chain.nodes[index].tree in open) {
                if (blocks.none { it.open }) defer(matched, Deferred(chain, blocks), reached)
            } else if (reached.trees.addAll(matched)) {
                changed = true
                reached.used += chain
            }
        }
        return changed
    }

    private fun defer(
        trees: List<String>,
        deferred: Deferred,
        reached: Reached
    ) {
        if (deferred.blocks.isEmpty()) return
        for (tree in trees) {
            val known = reached.deferred[tree].orEmpty()
            if (known.none { it.chain == deferred.chain && it.blocks == deferred.blocks }) {
                reached.deferred[tree] = known + deferred
            }
        }
    }

    private fun exempted(
        commit: String,
        reached: Reached
    ): Boolean {
        val tree = checkNotNull(trees.tree(commit))
        val parent =
            if (tree in reached.trees) null else trees.parents(commit).firstOrNull { trees.tree(it) in reached.trees }
        return parent != null && tree !in open && exempt(parent, commit) && reached.trees.add(tree)
    }

    private fun rebased(
        bases: List<String>,
        reached: Reached,
        pushed: Map<String, String>
    ): Boolean {
        val missing = pushed.values.toSet() - reached.trees
        val hit =
            candidates(bases)
                .takeIf { missing.isNotEmpty() }
                .orEmpty()
                .mapNotNull { rebase -> merged(rebase)?.takeIf { it in missing && it !in open }?.let { rebase to it } }
                .firstOrNull { (rebase, tree) -> rebase.blocks.isEmpty() || reached.origins[tree] == null }
        hit?.let { (rebase, tree) ->
            reached.origins[tree] = rebase.chain to rebase.index
            if (rebase.blocks.isEmpty()) {
                reached.trees += tree
                reached.used += rebase.chain
                reached.rebased += rebase.base
            } else {
                defer(listOf(tree), Deferred(rebase.chain, rebase.blocks), reached)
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
        val index: Int,
        val head: String,
        val blocks: List<RecordChain.Block>
    )

    private fun candidates(bases: List<String>): Sequence<Rebase> =
        chains.asSequence().flatMap { chain ->
            (1 until chain.nodes.size).asSequence().flatMap { index ->
                val blocks = chain.blocks(index)
                val head =
                    chain.nodes[index].commit?.takeIf { blocks.none { it.open } && chain.nodes[index].tree !in open }
                val froms = listOfNotNull(chain.nodes[0].commit, chain.nodes[index - 1].commit).distinct()
                froms.asSequence().flatMap { from ->
                    bases.asSequence().mapNotNull { base -> head?.let { Rebase(chain, base, from, index, it, blocks) } }
                }
            }
        }

    private fun open(): Map<String, List<Open>> {
        val closed =
            chains
                .flatMap { chain ->
                    chain.records
                        .last()
                        .findings
                        .filter { !it.blocks }
                        .map { it.record to it.id }
                }.toSet()
        return chains
            .flatMap { chain ->
                chain.open
                    .filter { (it.finding.record to it.finding.id) !in closed }
                    .flatMap { block ->
                        (block.from until block.until).map { chain.nodes[it].tree to Open(chain, block) }
                    }
            }.groupBy({ it.first }, { it.second })
    }
}
