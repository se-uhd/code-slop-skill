package de.seuhd.codeslop.cli.review

/** A reviewed commit and its tree, or a snapshot of the working tree with [commit] as HEAD. */
data class Node(
    val commit: String?,
    val tree: String
) {
    fun json(): Map<String, Any?> = mapOf("commit" to commit, "tree" to tree)

    companion object {
        fun of(value: Any?): Node? {
            val fields = value as? Map<*, *>
            val tree = fields?.get("tree") as? String
            return tree?.let { Node(fields["commit"] as? String, it) }
        }
    }
}

/**
 * A finding in a chain of review records, with its [state] and the [record] that found it. Its lines exist from the
 * [node] of that record on. A verification pass can confirm that the finding may be accepted ([acceptable]).
 * `--accepted` adds the [reason], and with `--maintainer`, it records an acceptance by the [maintainer] without that
 * confirmation. `--fixed` names the [fixed] commit.
 */
data class RecordFinding(
    val id: String,
    val title: String,
    val severity: String,
    val places: List<Place>,
    val state: String,
    val node: Int,
    val record: String,
    val acceptable: Boolean = false,
    val reason: String? = null,
    val fixed: String? = null,
    val maintainer: Boolean = false
) {
    /** Whether the finding blocks a push, which it does while it is open or closed in part. */
    val blocks: Boolean get() = state != ReportFindings.CLOSED && state != ReportFindings.ACCEPTED

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "id" to id,
            "title" to title,
            "severity" to severity,
            "places" to places.map { it.toString() },
            "state" to state,
            "node" to node,
            "record" to record,
            "acceptable" to acceptable,
            "reason" to reason,
            "fixed" to fixed,
            "maintainer" to maintainer
        )

    companion object {
        fun of(value: Any?): RecordFinding? {
            val fields = (value as? Map<*, *>).orEmpty()
            val id = fields["id"] as? String
            val severity = fields["severity"] as? String
            val state = fields["state"] as? String
            return if (id == null || severity == null || state == null) {
                null
            } else {
                RecordFinding(
                    id = id,
                    title = (fields["title"] as? String).orEmpty(),
                    severity = severity,
                    places = (fields["places"] as? List<*>).orEmpty().filterIsInstance<String>().map(Place::stored),
                    state = state,
                    node = (fields["node"] as? Long)?.toInt() ?: 0,
                    record = (fields["record"] as? String).orEmpty(),
                    acceptable = fields["acceptable"] == true,
                    reason = fields["reason"] as? String,
                    fixed = fields["fixed"] as? String,
                    maintainer = fields["maintainer"] == true
                )
            }
        }
    }
}

/**
 * The cost of a review, taken from the events of its subagents: their number, the minutes from the first start to the
 * last stop, and the tokens when the client reports them.
 */
data class Cost(
    val subagents: Int,
    val minutes: Long?,
    val tokens: Long?
) {
    override fun toString(): String {
        val time = minutes?.let { "$it min" } ?: "time unknown"
        return "$subagents subagents, $time, ${tokens?.let { "$it tokens" } ?: "tokens unknown"}"
    }

    fun json(): Map<String, Any?> = mapOf("subagents" to subagents, "minutes" to minutes, "tokens" to tokens)

    companion object {
        val UNKNOWN = Cost(0, null, null)

        fun of(value: Any?): Cost {
            val fields = value as? Map<*, *> ?: return UNKNOWN
            val count = (fields["subagents"] as? Long)?.toInt() ?: 0
            return Cost(count, fields["minutes"] as? Long, fields["tokens"] as? Long)
        }
    }
}

/**
 * The record of a review (ADR 016), with its [kind], the [nodes] from the base to the head, and the findings of the
 * chain that ends with this record. The [subagents] witnessed the review, and the list is empty for an unwitnessed
 * record. For a review of the working tree, the head is the tree of the tracked and staged files, and [untracked]
 * holds the other files.
 */
data class ReviewRecord(
    val id: String,
    val kind: String,
    val previous: String?,
    /** The run ID that the run line of each brief in the review names. */
    val run: String?,
    val time: String,
    val nodes: List<Node>,
    val worktree: Boolean,
    val untracked: Map<String, String>,
    val findings: List<RecordFinding>,
    val witnessed: Boolean,
    val client: String?,
    val session: String?,
    val subagents: List<Subagent>,
    val cost: Cost,
    val lines: Int,
    val report: String
) {
    val base: Node get() = nodes.first()
    val head: Node get() = nodes.last()

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "id" to id,
            "kind" to kind,
            "previous" to previous,
            "run" to run,
            "time" to time,
            "nodes" to nodes.map { it.json() },
            "worktree" to worktree,
            "untracked" to untracked,
            "findings" to findings.map { it.json() },
            "witnessed" to witnessed,
            "client" to client,
            "session" to session,
            "subagents" to subagents.map { it.json() },
            "cost" to cost.json(),
            "lines" to lines,
            "report" to report
        )

    companion object {
        const val FULL = "full"
        const val SHORT = "short"
        const val VERIFY = "verify"
        val KINDS = listOf(FULL, SHORT, VERIFY)

        fun of(value: Any?): ReviewRecord? {
            val fields = (value as? Map<*, *>).orEmpty()
            val nodes = (fields["nodes"] as? List<*>).orEmpty().mapNotNull(Node::of)
            val id = fields["id"] as? String
            val kind = fields["kind"] as? String
            return if (id == null || kind == null || nodes.isEmpty()) {
                null
            } else {
                ReviewRecord(
                    id = id,
                    kind = kind,
                    previous = fields["previous"] as? String,
                    run = fields["run"] as? String,
                    time = (fields["time"] as? String).orEmpty(),
                    nodes = nodes,
                    worktree = fields["worktree"] == true,
                    untracked =
                        (fields["untracked"] as? Map<*, *>)
                            .orEmpty()
                            .entries
                            .mapNotNull { (path, blob) -> (blob as? String)?.let { path.toString() to it } }
                            .toMap(),
                    findings = (fields["findings"] as? List<*>).orEmpty().mapNotNull(RecordFinding::of),
                    witnessed = fields["witnessed"] == true,
                    client = fields["client"] as? String,
                    session = fields["session"] as? String,
                    subagents = (fields["subagents"] as? List<*>).orEmpty().mapNotNull(Subagent::of),
                    cost = Cost.of(fields["cost"]),
                    lines = (fields["lines"] as? Long)?.toInt() ?: 0,
                    report = (fields["report"] as? String).orEmpty()
                )
            }
        }
    }
}
