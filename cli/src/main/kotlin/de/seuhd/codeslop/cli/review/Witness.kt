package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Handovers
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.hook.Session
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant

/**
 * The witness of a review (ADR 016). The hooks record each start and end of a subagent in the session record. They
 * keep the hashes of the brief and of the result, the roles of [Briefs] that the brief fills, the time, and the usage.
 * Claude Code passes the brief before the call of `Agent` and the agent ID and the usage after it. The result comes in
 * `SubagentHandback`, after a call in the foreground, or in `SubagentStop`.
 */
class Witness(
    load: () -> Briefs = Briefs::bundled,
    private val clock: Clock = Clock.systemUTC()
) {
    private val briefs: Briefs by lazy(load)

    /** Whether [event] starts or ends a subagent, so that [record] needs it. */
    fun concerns(event: HookEvent): Boolean =
        event.name == "SubagentStop" || event.tool == START || event.tool == HANDBACK

    /** Records [event] in [session] when it starts or ends a subagent. */
    fun record(
        event: HookEvent,
        session: Session
    ) {
        val now = Instant.now(clock).toString()
        when {
            event.name == "PreToolUse" && event.tool == START -> {
                start(event, now)?.let { started -> session.update { it.copy(subagents = put(it.subagents, started)) } }
            }

            event.name == "PreToolUse" && event.tool == HANDBACK -> {
                ended(session, event.agentId, Handovers.report(event), now)
            }

            event.name in AFTER && event.tool == START -> {
                returned(event, session, now)
            }

            event.name == "SubagentStop" -> {
                ended(session, event.agentId, event.lastMessage, now)
            }
        }
    }

    private fun start(
        event: HookEvent,
        now: String
    ): Subagent? {
        val brief = Handovers.brief(event)
        val call = event.toolUseId
        return if (brief == null || call == null) {
            null
        } else {
            Subagent(
                call = call,
                client = event.client,
                brief = sha256(brief),
                roles = briefs.roles(brief),
                names =
                    HEX
                        .findAll(brief.lowercase())
                        .map { it.value }
                        .distinct()
                        .take(MAX_NAMES)
                        .toList() +
                        listOfNotNull(WORKTREE.takeIf { WORD.containsMatchIn(brief) }),
                start = now
            )
        }
    }

    private fun returned(
        event: HookEvent,
        session: Session,
        now: String
    ) {
        val response = (event.response as? Map<*, *>).orEmpty()
        val agent = (response["agentId"] ?: response["agent_id"]) as? String
        val async = response["status"] == "async_launched" || response["isAsync"] == true
        val text = if (async) null else text(response["content"] ?: response["result"])
        session.update { record ->
            val started = record.subagents.firstOrNull { it.call == event.toolUseId } ?: return@update record
            val early = record.subagents.firstOrNull { it.call.isEmpty() && agent != null && it.agent == agent }
            var merged =
                started.copy(
                    agent = agent ?: started.agent,
                    tokens = tokens(response),
                    millis = millis(response)
                )
            if (early != null) {
                merged = merged.copy(end = early.end, result = early.result, confirmed = early.confirmed)
                merged = merged.copy(refuted = early.refuted, states = early.states)
            }
            if (text != null) merged = withResult(merged.copy(end = now), text)
            record.copy(subagents = put(record.subagents - listOfNotNull(early), merged))
        }
    }

    private fun ended(
        session: Session,
        agent: String?,
        text: String?,
        now: String
    ) {
        if (agent == null) return
        session.update { record ->
            val known = record.subagents.firstOrNull { it.agent == agent } ?: Subagent(call = "", agent = agent)
            val ended =
                known.copy(end = now).let {
                    if (text != null &&
                        it.result == null
                    ) {
                        withResult(it, text)
                    } else {
                        it
                    }
                }
            record.copy(subagents = put(record.subagents, ended))
        }
    }

    private fun put(
        subagents: List<Subagent>,
        subagent: Subagent
    ): List<Subagent> {
        val index =
            subagents.indexOfFirst {
                if (subagent.call.isEmpty()) {
                    it.call.isEmpty() && it.agent == subagent.agent
                } else {
                    it.call ==
                        subagent.call
                }
            }
        return if (index < 0) subagents + subagent else subagents.toMutableList().also { it[index] = subagent }
    }

    private fun withResult(
        subagent: Subagent,
        text: String
    ): Subagent {
        val verdicts = VERDICT.findAll(text).map { it.groupValues[1].lowercase() }.toList()
        val states = STATE.findAll(text).associate { it.groupValues[1] to it.groupValues[2].lowercase() }
        val added = NEW.findAll(text).count()
        return subagent.copy(
            result = sha256(text),
            confirmed = verdicts.count { it == "confirmed" }.takeIf { verdicts.isNotEmpty() },
            refuted = verdicts.count { it == "refuted" }.takeIf { verdicts.isNotEmpty() },
            states = states.takeIf { it.isNotEmpty() },
            added = added.takeIf { states.isNotEmpty() || it > 0 }
        )
    }

    private fun text(value: Any?): String? =
        when (value) {
            is String -> value
            is List<*> -> value.mapNotNull { (it as? Map<*, *>)?.get("text") as? String }.joinToString("\n")
            else -> null
        }?.takeIf { it.isNotBlank() }

    private fun tokens(response: Map<*, *>): Long? =
        response["totalTokens"] as? Long
            ?: (response["usage"] as? Map<*, *>)?.let { usage ->
                USAGE.mapNotNull { usage[it] as? Long }.takeIf { it.isNotEmpty() }?.sum()
            }

    private fun millis(response: Map<*, *>): Long? = response["totalDurationMs"] as? Long

    companion object {
        private const val START = "agent"
        private const val HANDBACK = "subagenthandback"
        private val AFTER = setOf("PostToolUse", "PostToolUseFailure")
        private val HEX = Regex("""\b[0-9a-f]{7,64}\b""")
        private const val MAX_NAMES = 50
        private val VERDICT = Regex("""(?m)^###\s+\S+?:\s*(confirmed|refuted)\b""", RegexOption.IGNORE_CASE)
        private val STATE =
            Regex("""(?m)^###\s+(F\d+):\s*(closed in part|closed|open|accepted)\b""", RegexOption.IGNORE_CASE)
        private val NEW = Regex("""(?m)^###\s+new-\d+\.""")
        private const val WORKTREE = "worktree"
        private val WORD = Regex("""\b$WORKTREE\b""")
        private val USAGE =
            listOf("input_tokens", "output_tokens", "cache_creation_input_tokens", "cache_read_input_tokens")

        /** The SHA-256 of [text] in hexadecimal. */
        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
