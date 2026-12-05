package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Handovers
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.hook.Session
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant

/**
 * The witness of a review (ADR 016). The hooks record each start and end of a subagent in the session record. They
 * keep the hashes of the brief and of the result, the roles and the run of [Briefs] that the brief names, the time, and
 * the usage. Claude Code passes the brief before the call of `Agent` and the agent ID and the usage after it. The
 * result comes in `SubagentHandback`, after a call in the foreground, or in `SubagentStop`. The witness keeps the hash
 * of each text of `SendMessage` with the subagent of its ID or name, or with each subagent without an ID and a name.
 */
class Witness(
    load: () -> Briefs = Briefs::bundled,
    private val clock: Clock = Clock.systemUTC()
) {
    private val briefs: Briefs by lazy(load)

    /** Whether [event] starts or ends a subagent, so that [record] needs it. */
    fun concerns(event: HookEvent): Boolean =
        event.name == "SubagentStop" || event.tool == START || event.tool == HANDBACK || event.tool == MESSAGE

    /** Records [event] in [session] when it starts, continues, or ends a subagent. */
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

            event.name == "PreToolUse" && event.tool == MESSAGE -> {
                message(event, session)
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
                name = (event.input["name"] ?: event.input["description"]) as? String,
                brief = sha256(brief),
                roles = briefs.roles(brief),
                run = briefs.run(brief),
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
                merged = merged.copy(end = early.end, result = early.result, verdicts = early.verdicts)
                merged = merged.copy(states = early.states, added = early.added)
            }
            if (text != null) merged = merged.copy(end = now).withResult(text)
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
            val ended = known.copy(end = now).let { if (text != null) it.withResult(text) else it }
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

    private fun message(
        event: HookEvent,
        session: Session
    ) {
        val text = Handovers.brief(event) ?: return
        val to = (event.input["to"] ?: event.input["recipient"]) as? String
        session.update { record ->
            val started = record.subagents.filter { it.call.isNotEmpty() }
            val byId = started.filter { it.agent == to }
            val named =
                byId
                    .ifEmpty { started.filter { to != null && it.name == to } }
                    .ifEmpty { started.filter { it.agent == null && it.name == null } }
            val hash = sha256(text)
            val updated =
                named.fold(record.subagents) { all, agent ->
                    put(
                        all,
                        agent.copy(
                            messages =
                                agent.messages + hash
                        )
                    )
                }
            record.copy(subagents = updated)
        }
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
        private const val MESSAGE = "sendmessage"
        private val AFTER = setOf("PostToolUse", "PostToolUseFailure")
        private val USAGE =
            listOf("input_tokens", "output_tokens", "cache_creation_input_tokens", "cache_read_input_tokens")

        /** The SHA-256 of [text] in hexadecimal. */
        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
