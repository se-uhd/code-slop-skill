package de.seuhd.codeslop.cli.review

/**
 * A chain of review records that `--previous` links (ADR 016). Its nodes are those of its records in order, and the
 * node where a record continues the one before it appears once. A finding blocks the nodes from its own node up to the
 * head node of the record that closed or accepted it, or up to the end while it is open.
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

    /** The open findings of the last record, which stop a push through the nodes that hold their lines. */
    val blocking: List<RecordFinding> get() = last.findings.filter { it.blocks }

    private val blocks: List<Block> =
        last.findings
            .map { finding ->
                val closed = records.firstOrNull { record -> record.findings.any { it.id == finding.id && !it.blocks } }
                val until = closed?.let { head(it) } ?: nodes.size
                Block(finding, (offsets[finding.record] ?: 0) + finding.node, until, closed)
            }.filter { it.from < it.until }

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
}
