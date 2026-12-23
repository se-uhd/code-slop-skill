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
 * An issue of a review record with its status [state], which the report of a later review with `--previous` sets, also
 * to `accepted` when the verifier confirms the reason for the risk acceptance.
 */
data class RecordIssue(
    val id: String,
    val title: String,
    val severity: String,
    val places: List<Place>,
    val state: String
) {
    /** Whether the issue stops a push, which it does while it is open or closed in part. */
    val open: Boolean get() = state != ReportIssues.CLOSED && state != ReportIssues.ACCEPTED

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "id" to id,
            "title" to title,
            "severity" to severity,
            "places" to places.map { it.toString() },
            "state" to state
        )

    companion object {
        fun of(value: Any?): RecordIssue? {
            val fields = (value as? Map<*, *>).orEmpty()
            val id = fields["id"] as? String
            val severity = fields["severity"] as? String
            val state = fields["state"] as? String
            return if (id == null || severity == null || state == null) {
                null
            } else {
                RecordIssue(
                    id = id,
                    title = (fields["title"] as? String).orEmpty(),
                    severity = severity,
                    places = (fields["places"] as? List<*>).orEmpty().filterIsInstance<String>().map(Place::stored),
                    state = state
                )
            }
        }
    }
}

/**
 * The record of a review (ADR 027): its [kind], the [base] and the [head] of the reviewed change, the hash of its
 * [report], and the status of each issue. With [previous], the base is that of the previous record, so the record
 * covers the change from there. For a review of the working tree, the head is the tree of the tracked and staged files,
 * and [untracked] holds the other files. [json] gives the fields that the hash of the record covers.
 */
data class ReviewRecord(
    val id: String,
    val kind: String,
    val previous: String?,
    val time: String,
    val base: Node,
    val head: Node,
    val worktree: Boolean,
    val untracked: Map<String, String>,
    val issues: List<RecordIssue>,
    val report: String
) {
    fun json(): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "id" to id,
            "kind" to kind,
            "previous" to previous,
            "time" to time,
            BASE to base.json(),
            HEAD to head.json(),
            "worktree" to worktree,
            "untracked" to untracked,
            ISSUES to issues.map { it.json() },
            "report" to report
        )

    companion object {
        const val FULL = "full"
        const val SHORT = "short"
        const val FOLLOW_UP = "follow-up"

        /** The review types that `--type` takes. */
        val KINDS = listOf(FULL, SHORT, FOLLOW_UP)

        private const val BASE = "base"
        private const val HEAD = "head"
        private const val ISSUES = "issues"

        fun of(value: Any?): ReviewRecord? {
            val fields = (value as? Map<*, *>).orEmpty()
            val id = fields["id"] as? String
            val kind = fields["kind"] as? String
            val range = Node.of(fields[BASE])?.let { base -> Node.of(fields[HEAD])?.let { base to it } }
            return if (id == null || kind == null || range == null) {
                null
            } else {
                ReviewRecord(
                    id = id,
                    kind = kind,
                    previous = fields["previous"] as? String,
                    time = (fields["time"] as? String).orEmpty(),
                    base = range.first,
                    head = range.second,
                    worktree = fields["worktree"] == true,
                    untracked =
                        (fields["untracked"] as? Map<*, *>)
                            .orEmpty()
                            .entries
                            .mapNotNull { (path, blob) -> (blob as? String)?.let { path.toString() to it } }
                            .toMap(),
                    issues = (fields[ISSUES] as? List<*>).orEmpty().mapNotNull(RecordIssue::of),
                    report = (fields["report"] as? String).orEmpty()
                )
            }
        }
    }
}
