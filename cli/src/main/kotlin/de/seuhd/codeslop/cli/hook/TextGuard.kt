package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.security.MessageDigest

/**
 * Decides on the texts that a tool call is about to post or to hand to another agent (docs/design.md). It refuses
 * texts with blocking findings, or texts that code-slop cannot read, once. The identical texts pass the next time: a
 * post after the user agreed, where the client can ask, and a brief or a report with a note. At most
 * [maxRefusals] refusals of one kind follow a prompt. The session record keeps the hashes, the counts, and the decision
 * of each call by its `tool_use_id`. [exemption] is the exemption comment in the form that the repository requires.
 */
class TextGuard(
    private val session: Session,
    private val maxRefusals: Int,
    private val exemption: String
) {
    sealed interface Decision {
        /** Let the call run, and give [note] to the agent when it is not null. */
        data class Allow(
            val note: String?
        ) : Decision

        /** Refuse the call and give [reason] to the agent. */
        data class Deny(
            val reason: String
        ) : Decision

        /** Ask the user whether the call may run, with [reason] in the question. */
        data class Ask(
            val reason: String
        ) : Decision
    }

    fun decide(
        kind: SessionText,
        texts: List<Text>,
        findings: TextFindings,
        canAsk: Boolean,
        toolUseId: String?,
        unreadable: List<String> = emptyList()
    ): Decision {
        var decision: Decision = Decision.Allow(null)
        session.update { record ->
            val earlier = toolUseId?.let(record.decisions::get)?.let(::parse)
            if (earlier != null) {
                decision = earlier
                return@update record
            }
            val hash = hash(kind, texts, unreadable)
            val count = record.refusals[kind.key] ?: 0
            decision =
                when {
                    findings.blocking.isEmpty() && unreadable.isEmpty() -> Decision.Allow(note(kind, findings))
                    hash in record.refused || count >= maxRefusals -> again(kind, findings, canAsk, unreadable)
                    else -> Decision.Deny(refusal(kind, findings, canAsk, unreadable))
                }
            val refused = decision is Decision.Deny
            record.copy(
                refused = if (refused) (record.refused - hash + hash).takeLast(MAX_HASHES) else record.refused,
                refusals = if (refused) record.refusals + (kind.key to count + 1) else record.refusals,
                decisions =
                    toolUseId?.let { id ->
                        (record.decisions + (id to write(decision)))
                            .entries
                            .toList()
                            .takeLast(MAX_DECISIONS)
                            .associate { it.key to it.value }
                    } ?: record.decisions
            )
        }
        return decision
    }

    private fun again(
        kind: SessionText,
        findings: TextFindings,
        canAsk: Boolean,
        unreadable: List<String>
    ): Decision {
        val list = list(unreadable + findings.blocking.map { it.toString() } + findings.notes.map { it.toString() })
        return if (kind == SessionText.POST && canAsk) {
            Decision.Ask(
                "code-slop: the agent sends this ${kind.noun} again, which the writing rules find problems in or " +
                    "code-slop cannot read (${findings.blocking.size + unreadable.size}):\n$list"
            )
        } else {
            Decision.Allow(
                "code-slop let the ${kind.noun} through, which it refused before, with these findings of the writing " +
                    "rules:\n$list"
            )
        }
    }

    private fun refusal(
        kind: SessionText,
        findings: TextFindings,
        canAsk: Boolean,
        unreadable: List<String>
    ): String {
        val then =
            if (kind == SessionText.POST && canAsk) "code-slop asks the user before it goes out" else "it goes through"
        val problems =
            listOfNotNull(
                findings.blocking.takeIf { it.isNotEmpty() }?.let {
                    "the writing rules find problems in it (${it.size}):\n" +
                        list(it.map { finding -> finding.toString() })
                },
                unreadable.takeIf { it.isNotEmpty() }?.let {
                    "code-slop cannot read the text that the command posts (${it.size}):\n" + list(it)
                }
            )
        val notes =
            if (findings.notes.isEmpty()) {
                ""
            } else {
                "\nThese findings do not block it:\n" +
                    list(findings.notes.map { it.toString() })
            }
        val rewrite =
            if (unreadable.isEmpty()) {
                ""
            } else {
                "\nWrite the command so that its text is in the line or in a file that exists before the call, such " +
                    "as `gh pr comment <n> --body-file <file>`, and send it again."
            }
        return "code-slop refused this ${kind.noun}, because " + problems.joinToString("\nAlso, ") + notes + rewrite +
            "\nRewrite the ${kind.noun} and send it again. For a justified case, add the HTML comment " +
            "`<!-- $exemption -->` to the text. If the ${kind.noun} is right as it is, send it again unchanged, and " +
            "$then."
    }

    private fun note(
        kind: SessionText,
        findings: TextFindings
    ): String? {
        val parts =
            listOfNotNull(
                findings.notes.takeIf { it.isNotEmpty() }?.let {
                    "code-slop: the writing rules note these points in the ${kind.noun}, which do not block it:\n" +
                        list(it.map { finding -> finding.toString() })
                },
                findings.failures.takeIf { it.isNotEmpty() }?.let {
                    "code-slop could not check the ${kind.noun}:\n" + list(it)
                }
            )
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun list(lines: List<String>): String = lines.joinToString("\n") { "- $it" }

    private fun hash(
        kind: SessionText,
        texts: List<Text>,
        unreadable: List<String>
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(
                (listOf(kind.key) + texts.flatMap { listOf(it.label, it.body) } + unreadable)
                    .joinToString("\u0000")
                    .toByteArray()
            ).joinToString("") { "%02x".format(it) }

    private fun write(decision: Decision): String =
        Json.write(
            when (decision) {
                is Decision.Allow -> mapOf("decision" to "allow", "text" to decision.note)
                is Decision.Deny -> mapOf("decision" to "deny", "text" to decision.reason)
                is Decision.Ask -> mapOf("decision" to "ask", "text" to decision.reason)
            }
        )

    private fun parse(stored: String): Decision? {
        val values = runCatching { Json.parse(stored) }.getOrNull() as? Map<*, *> ?: return null
        val text = values["text"] as? String
        return when (values["decision"]) {
            "allow" -> Decision.Allow(text)
            "deny" -> text?.let(Decision::Deny)
            "ask" -> text?.let(Decision::Ask)
            else -> null
        }
    }

    private companion object {
        const val MAX_HASHES = 50
        const val MAX_DECISIONS = 20
    }
}
