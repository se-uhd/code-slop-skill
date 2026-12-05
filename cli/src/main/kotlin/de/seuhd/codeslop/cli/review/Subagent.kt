package de.seuhd.codeslop.cli.review

/**
 * A subagent that the hooks of a session saw, from the call that started it to its result (ADR 016). It keeps the
 * hashes of the brief and of the result, never their text, and what `review-record` needs from them.
 */
data class Subagent(
    /** The ID of the tool call that started the subagent, or an empty text for an end before that call returned. */
    val call: String,
    /** The ID of the subagent, which the end of the call and `SubagentStop` name. */
    val agent: String? = null,
    val client: String = "claude",
    /** The SHA-256 of the brief, or null when the client hides it. */
    val brief: String? = null,
    /** The roles of [Briefs] that the brief fills, each with the text of its first placeholder, such as the area. */
    val roles: Map<String, String> = emptyMap(),
    /** The hexadecimal words of 7 to 64 characters in the brief, and `worktree`, which name the range of the review. */
    val names: List<String> = emptyList(),
    /** The start and the end as ISO-8601 instants. */
    val start: String? = null,
    val end: String? = null,
    /** The SHA-256 of the result. */
    val result: String? = null,
    /** The findings that a disprover confirmed and refuted in its result. */
    val confirmed: Int? = null,
    val refuted: Int? = null,
    /** The verdict of a verification pass on each finding of the previous record, by the ID of the finding. */
    val states: Map<String, String>? = null,
    /** The new findings in the result of a verification pass. */
    val added: Int? = null,
    val tokens: Long? = null,
    val millis: Long? = null
) {
    /** Whether the brief names [commit], by a prefix of at least 7 characters. */
    fun names(commit: String): Boolean = names.any { commit.startsWith(it) || it.startsWith(commit) }

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "call" to call,
            "agent" to agent,
            "client" to client,
            "brief" to brief,
            "roles" to roles,
            "names" to names,
            "start" to start,
            "end" to end,
            "result" to result,
            "confirmed" to confirmed,
            "refuted" to refuted,
            "states" to states,
            "added" to added,
            "tokens" to tokens,
            "millis" to millis
        ).filterValues { it != null }

    companion object {
        /** The subagent of the JSON object [value], or null when it has no call. */
        fun of(value: Any?): Subagent? {
            val fields = (value as? Map<*, *>).orEmpty()
            return (fields["call"] as? String)?.let { call ->
                Subagent(
                    call = call,
                    agent = fields["agent"] as? String,
                    client = fields["client"] as? String ?: "claude",
                    brief = fields["brief"] as? String,
                    roles = strings(fields["roles"]),
                    names = (fields["names"] as? List<*>).orEmpty().filterIsInstance<String>(),
                    start = fields["start"] as? String,
                    end = fields["end"] as? String,
                    result = fields["result"] as? String,
                    confirmed = (fields["confirmed"] as? Long)?.toInt(),
                    refuted = (fields["refuted"] as? Long)?.toInt(),
                    states = (fields["states"] as? Map<*, *>)?.let(::strings),
                    added = (fields["added"] as? Long)?.toInt(),
                    tokens = fields["tokens"] as? Long,
                    millis = fields["millis"] as? Long
                )
            }
        }

        private fun strings(value: Any?): Map<String, String> =
            (value as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (key, text) -> (text as? String)?.let { key.toString() to it } }
                .toMap()
    }
}
