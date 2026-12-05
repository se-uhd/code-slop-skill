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
    /** The name that the call of `Agent` gave the subagent, by which `SendMessage` can address it. */
    val name: String? = null,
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
    /** The new findings in the result of a verification pass, `new-<n>`, each with its severity. */
    val added: Map<String, String>? = null,
    /** The SHA-256 of each text that `SendMessage` gave the subagent after its brief, so that it is no witness. */
    val messages: List<String> = emptyList(),
    val tokens: Long? = null,
    val millis: Long? = null
) {
    /** Whether the brief names [run], with a prefix of at least 7 characters for each commit or tree. */
    fun belongsTo(run: Briefs.Run): Boolean {
        val named = this.run ?: return false
        return named.id == run.id && same(named.base, run.base) && same(named.target, run.target)
    }

    /** This subagent with its result [text]: its hash, and the verdicts, the states, and the new findings in it. */
    fun withResult(text: String): Subagent {
        val verdicts = VERDICT.findAll(text).associate { it.groupValues[1] to verdict(it) }
        val states = STATE.findAll(text).associate { it.groupValues[1] to it.groupValues[2].lowercase() }
        val added =
            NEW.findAll(text).associate { match ->
                val body = text.substring(match.range.last + 1).let { rest -> rest.substring(0, end(rest)) }
                match.groupValues[1] to
                    SEVERITY
                        .find(body)
                        ?.groupValues
                        ?.get(1)
                        ?.lowercase()
                        .orEmpty()
            }
        return copy(
            result = Witness.sha256(text),
            verdicts = verdicts.takeIf { it.isNotEmpty() },
            states = states.takeIf { it.isNotEmpty() },
            added = added.takeIf { states.isNotEmpty() || it.isNotEmpty() }
        )
    }

    fun json(): Map<String, Any?> =
        linkedMapOf(
            "call" to call,
            "agent" to agent,
            "client" to client,
            "name" to name,
            "brief" to brief,
            "roles" to roles,
            "run" to run?.let { mapOf("id" to it.id, "base" to it.base, "target" to it.target) },
            "start" to start,
            "end" to end,
            "result" to result,
            "verdicts" to verdicts,
            "states" to states,
            "added" to added,
            "messages" to messages.takeIf { it.isNotEmpty() },
            "tokens" to tokens,
            "millis" to millis
        ).filterValues { it != null }

    companion object {
        /** The verdict of a disprover on a finding that it refuted. */
        const val REFUTED = "refuted"

        /** The verdict of a disprover that confirmed a finding without its severity. */
        const val CONFIRMED = "confirmed"

        private const val MIN_PREFIX = 7
        private val VERDICT =
            Regex(
                """(?m)^###\s+(\S+?):\s*(confirmed(?:\s+in\s+part)?(?:\s+as\s+(critical|major|minor))?|refuted)\b""",
                RegexOption.IGNORE_CASE
            )
        private val STATE =
            Regex("""(?m)^###\s+(F\d+):\s*(closed in part|closed|open|accepted)\b""", RegexOption.IGNORE_CASE)
        private val NEW = Regex("""(?m)^###\s+(new-\d+)\.""")
        private val HEADING = Regex("""(?m)^#{1,3}\s""")
        private val SEVERITY =
            Regex("""(?mi)^[\s>*+-]*(?:\*\*)?Severity(?:\*\*)?:(?:\*\*)?\s*(critical|major|minor)\b""")

        private fun verdict(match: MatchResult): String {
            val severity = match.groupValues[3].lowercase()
            return when {
                match.groupValues[2].lowercase() == REFUTED -> REFUTED
                severity.isNotEmpty() -> severity
                else -> CONFIRMED
            }
        }

        private fun end(rest: String): Int = HEADING.find(rest)?.range?.first ?: rest.length

        /** The subagent of the JSON object [value], or null when it has no call. */
        fun of(value: Any?): Subagent? {
            val fields = (value as? Map<*, *>).orEmpty()
            return (fields["call"] as? String)?.let { call ->
                Subagent(
                    call = call,
                    agent = fields["agent"] as? String,
                    client = fields["client"] as? String ?: "claude",
                    name = fields["name"] as? String,
                    brief = fields["brief"] as? String,
                    roles = strings(fields["roles"]),
                    run = run(fields["run"]),
                    start = fields["start"] as? String,
                    end = fields["end"] as? String,
                    result = fields["result"] as? String,
                    verdicts = (fields["verdicts"] as? Map<*, *>)?.let(::strings),
                    states = (fields["states"] as? Map<*, *>)?.let(::strings),
                    added = (fields["added"] as? Map<*, *>)?.let(::strings),
                    messages = (fields["messages"] as? List<*>).orEmpty().filterIsInstance<String>(),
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
