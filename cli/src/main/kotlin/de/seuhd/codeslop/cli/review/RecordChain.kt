package de.seuhd.codeslop.cli.review

/**
 * A chain of review records that `--previous` links (ADR 016). Its nodes are those of its records in order, and the
 * node where a record continues the one before it appears once. A finding blocks the nodes from its own node up to the
 * head node of the record that closed or accepted it, or up to the end while it is open. A record that opens it again
 * starts a new block, so that the last record that states the finding decides.
 */
class RecordChain(
    val records: List<ReviewRecord>,
    private val trees: Trees
) {
    /** A finding of the chain, the nodes [from] its node [until] the head of the record that [closed] it, if any. */
    class Block(
        val finding: RecordFinding,
        val from: Int,
        val until: Int,
        val closed: ReviewRecord?
    ) {
        /** Whether the finding is still open, so that it blocks each node after its own. */
        val open: Boolean get() = closed == null
    }

    val nodes: List<Node> = records.first().nodes + records.drop(1).flatMap { it.nodes.drop(1) }

    private val offsets: Map<String, Int> =
        records
            .runningFold(0) { offset, record -> offset + record.nodes.size - 1 }
            .zip(records)
            .associate { (offset, record) -> record.id to offset }

    private val last = records.last()

    private val blocks: List<Block> = last.findings.flatMap(::blocks).filter { it.from < it.until }

    /** The findings that the last record gives as open, each with the nodes that it blocks to the end. */
    val open: List<Block> get() = blocks.filter { it.open }

    private fun blocks(finding: RecordFinding): List<Block> {
        val blocks = mutableListOf<Block>()
        var from: Int? = null
        for (record in records) {
            val state = record.findings.firstOrNull { it.id == finding.id } ?: continue
            val start = from
            when {
                state.blocks && start == null -> {
                    from = start(record, finding)
                }

                !state.blocks && start != null -> {
                    blocks +=
                        Block(finding, start, head(record), record).also { from = null }
                }
            }
        }
        return blocks + listOfNotNull(from?.let { Block(finding, it, nodes.size, null) })
    }

    private fun start(
        record: ReviewRecord,
        finding: RecordFinding
    ): Int {
        val offset = offsets[record.id] ?: 0
        return if (record.id == finding.record || record == records.first()) {
            (offsets[finding.record] ?: offset) + finding.node
        } else {
            offset + 1
        }
    }

    /** The ID of the last record. */
    val id: String get() = last.id

    /** The blocks of the findings that hold the lines of the node [index]. */
    fun blocks(index: Int): List<Block> = blocks.filter { index >= it.from && index < it.until }

    /** The index of the head node of [record], which is a record of this chain. */
    fun head(record: ReviewRecord): Int = (offsets[record.id] ?: 0) + record.nodes.lastIndex

    /** Whether [tree] is the tree of [node], or of a reviewed working tree with some of its untracked files. */
    fun matches(
        node: Int,
        tree: String
    ): Boolean {
        val record = records.lastOrNull { head(it) == node }
        return nodes[node].tree == tree ||
            (record != null && record.worktree && trees.matchesWithout(nodes[node].tree, tree, record.untracked))
    }

    companion object {
        /** The chains of [records]: each path of `--previous` links from a record without a previous one. */
        fun of(
            records: List<ReviewRecord>,
            trees: Trees
        ): List<RecordChain> {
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
                following.flatMap { paths(it, next).map { path -> listOf(record) + path } }
            }
        }
    }
}
