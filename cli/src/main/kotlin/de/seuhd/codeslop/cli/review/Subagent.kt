package de.seuhd.codeslop.cli.review

/**
 * A subagent that the hooks of a session saw, from the call that started it to its last result (ADR 016). It keeps the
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
    /** The roles of [Briefs] that the brief fills, each with the text of its part of the areas. */
    val roles: Map<String, String> = emptyMap(),
    /** The run that the line of the run of the brief names, or null without that line. */
    val run: Briefs.Run? = null,
    /** The start and the last end as ISO-8601 instants. */
    val start: String? = null,
    val end: String? = null,
    /** The SHA-256 of the last result. */
    val result: String? = null,
    /** The verdict of a disprover on each finding by its ID: the severity that it confirmed, or `refuted`. */
    val verdicts: Map<String, String>? = null,
    /** The verdict of a verification pass on each finding of the previous record, by the ID of the finding. */
    val states: Map<String, String>? = null,
    /** The new findings in the result of a verification pass. */
    val added: Int? = null,
    val tokens: Long? = null,
    val millis: Long? = null
) {
    /** Whether the brief names [run], with a prefix of at least 7 characters for each commit or tree. */
    fun belongsTo(run: Briefs.Run): Boolean {
        val named = this.run ?: return false
        return named.id == run.id && same(named.base, run.base) && same(named.target, run.target)
    }

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "call" to call,
            "agent" to agent,
            "client" to client,
            "brief" to brief,
            "roles" to roles,
            "run" to run?.let { mapOf("id" to it.id, "base" to it.base, "target" to it.target) },
            "start" to start,
            "end" to end,
            "result" to result,
            "verdicts" to verdicts,
            "states" to states,
            "added" to added,
            "tokens" to tokens,
            "millis" to millis
        ).filterValues { it != null }

    companion object {
        /** The verdict of a disprover on a finding that it refuted. */
        const val REFUTED = "refuted"

        /** The verdict of a disprover that confirmed a finding without its severity. */
        const val CONFIRMED = "confirmed"

        private const val MIN_PREFIX = 7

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
                    run = run(fields["run"]),
                    start = fields["start"] as? String,
                    end = fields["end"] as? String,
                    result = fields["result"] as? String,
                    verdicts = (fields["verdicts"] as? Map<*, *>)?.let(::strings),
                    states = (fields["states"] as? Map<*, *>)?.let(::strings),
                    added = (fields["added"] as? Long)?.toInt(),
                    tokens = fields["tokens"] as? Long,
                    millis = fields["millis"] as? Long
                )
            }
        }

        private fun same(
            named: String,
            actual: String
        ): Boolean = named == actual || (named.length >= MIN_PREFIX && actual.startsWith(named))

        private fun run(value: Any?): Briefs.Run? {
            val fields = strings(value)
            val id = fields["id"]
            val base = fields["base"]
            val target = fields["target"]
            return if (id == null || base == null || target == null) null else Briefs.Run(id, base, target)
        }

        private fun strings(value: Any?): Map<String, String> =
            (value as? Map<*, *>)
                .orEmpty()
                .entries
                .mapNotNull { (key, text) -> (text as? String)?.let { key.toString() to it } }
                .toMap()
    }
}
