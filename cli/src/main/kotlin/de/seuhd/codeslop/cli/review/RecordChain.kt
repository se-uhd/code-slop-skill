package de.seuhd.codeslop.cli.review

/**
 * A chain of review records linked by `--previous` (ADR 016). Its nodes are the nodes of its records in order, and the
 * node where one record continues the previous record appears once. A finding blocks the nodes from its own node up to
 * the head node of the record that closed or accepted it, or to the end while it is open. A record that reopens the
 * finding starts a new block, so the state of the finding comes from the last record that lists it.
 */
class RecordChain(
    val records: List<ReviewRecord>,
    private val trees: Trees
) {
    /** A finding that blocks the nodes [from] its node [until] the head of the record that [closed] it, if any. */
    class Block(
        val finding: RecordFinding,
        val from: Int,
        val until: Int,
        val closed: ReviewRecord?
    ) {
        /** Whether the finding is still open, in which case it blocks every node after its own. */
        val open: Boolean get() = closed == null
    }

    val nodes: List<Node> = records.first().nodes + records.drop(1).flatMap { it.nodes.drop(1) }

    private val offsets: Map<String, Int> =
        records.map { it.id }.zip(records.runningFold(0) { offset, record -> offset + record.nodes.size - 1 }).toMap()

    private val last = records.last()

    private val blocks: List<Block> = last.findings.flatMap(::blocks)

    /** The findings that the last record lists as open, each with the nodes that it blocks up to the end. */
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
        val offset = offsets.getValue(record.id)
        return if (record.id == finding.record || record == records.first()) {
            (offsets[finding.record] ?: offset) + finding.node
        } else {
            offset + 1
        }
    }

    /** The ID of the last record. */
    val id: String get() = last.id

    /** The blocks that cover the node at [index]. */
    fun blocks(index: Int): List<Block> = blocks.filter { index >= it.from && index < it.until }

    /** The index of the head node of [record], which must belong to this chain. */
    fun head(record: ReviewRecord): Int = offsets.getValue(record.id) + record.nodes.lastIndex

    /** Whether [tree] is the tree of [node], or a reviewed working tree of [node] plus some of its untracked files. */
    fun matches(
        node: Int,
        tree: String
    ): Boolean {
        val record = records.lastOrNull { head(it) == node }
        return nodes[node].tree == tree ||
            (record != null && record.worktree && trees.matchesWithout(nodes[node].tree, tree, record.untracked))
    }

    companion object {
        /** The chains in [records]: each path of `--previous` links from a record without a previous record. */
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
