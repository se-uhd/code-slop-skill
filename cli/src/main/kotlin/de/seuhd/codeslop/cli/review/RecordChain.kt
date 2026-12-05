package de.seuhd.codeslop.cli.review

/**
 * A chain of review records that `--previous` links (ADR 016). Its nodes are those of its records in order, and the
 * node where a record continues the one before it appears once. The last record gives the state of each finding of the
 * chain.
 */
class RecordChain(
    val records: List<ReviewRecord>,
    private val trees: Trees
) {
    val nodes: List<Node> = records.first().nodes + records.drop(1).flatMap { it.nodes.drop(1) }

    private val offsets: Map<String, Int> =
        records
            .runningFold(0) { offset, record -> offset + record.nodes.size - 1 }
            .zip(records)
            .associate { (offset, record) -> record.id to offset }

    private val last = records.last()

    /** The open findings of the last record, which stop a push through the nodes that hold their lines. */
    val blocking: List<RecordFinding> get() = last.findings.filter { it.blocks }

    /** The index of the first node that an open finding of the chain reaches, or the count of the nodes. */
    val blocked: Int = blocking.minOfOrNull { (offsets[it.record] ?: 0) + it.node } ?: nodes.size

    /** The ID of the last record. */
    val id: String get() = last.id

    /** Whether [tree] is the tree of [node], or of a reviewed working tree with some of its untracked files. */
    fun matches(
        node: Int,
        tree: String
    ): Boolean {
        val record = records.lastOrNull { (offsets[it.id] ?: 0) + it.nodes.lastIndex == node }
        return nodes[node].tree == tree ||
            (record != null && record.worktree && trees.matchesWithout(nodes[node].tree, tree, record.untracked))
    }
}
