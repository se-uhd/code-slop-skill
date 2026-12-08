package de.seuhd.codeslop.cli.hook

import java.security.MessageDigest

/**
 * Decides on the texts that a tool call is about to post or to hand to another agent (docs/design.md). It refuses
 * texts with blocking findings, or texts that code-slop cannot read, once. The identical texts pass the next time: a
 * post after the user agreed, where the client can ask, and a brief or a report with a note. A report also passes with
 * changes outside the lines of its blocking findings. At most [maxRefusals] refusals of one kind follow a prompt. The
 * session record keeps the hashes, the counts, and the outcome of each call by its `tool_use_id` and texts.
 * [exemption] is the exemption comment of the repository.
 */
class TextGuard(
    private val session: Session,
    private val maxRefusals: Int,
    private val exemption: String
) {
    sealed interface Decision {
        /** Let the call run, and give [note] to the agent and [user] to the user when they are not null. */
        data class Allow(
            val note: String?,
            val user: String? = null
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

    /**
     * The decision on [texts] of [kind] with [findings] and the reasons why code-slop cannot read some of them in
     * [unreadable], for a call [toolUseId] of the [client] `claude`, `codex`, or `pi`.
     */
    fun decide(
        kind: SessionText,
        texts: List<Text>,
        findings: TextFindings,
        client: String,
        toolUseId: String?,
        unreadable: List<String> = emptyList()
    ): Decision {
        val hash = hash(kind, texts, unreadable)
        val same = if (kind == SessionText.REPORT) same(kind, texts, findings, unreadable) else null
        val hashes = listOfNotNull(hash, same)
        val key = toolUseId?.let { "$it:$hash" }
        val blocks = findings.blocking.isNotEmpty() || unreadable.isNotEmpty()
        var outcome = ALLOW
        session.update { record ->
            val earlier = key?.let(record.decisions::get)
            outcome = earlier ?: outcome(record, kind, hashes, blocks)
            if (earlier == null) recorded(record, kind, hashes, key, outcome) else record
        }
        return when (outcome) {
            DENY -> Decision.Deny(refusal(kind, findings, client, unreadable))
            AGAIN -> again(kind, findings, client, unreadable)
            else -> Decision.Allow(note(kind, findings))
        }
    }

    private fun outcome(
        record: Session.Record,
        kind: SessionText,
        hashes: List<String>,
        blocks: Boolean
    ): String =
        when {
            !blocks -> ALLOW
            hashes.any { it in record.refused } || (record.refusals[kind.key] ?: 0) >= maxRefusals -> AGAIN
            else -> DENY
        }

    private fun recorded(
        record: Session.Record,
        kind: SessionText,
        hashes: List<String>,
        key: String?,
        outcome: String
    ): Session.Record {
        val refused = outcome == DENY
        val count = record.refusals[kind.key] ?: 0
        val decisions = key?.let { record.decisions + (it to outcome) } ?: record.decisions
        return record.copy(
            refused =
                if (refused) {
                    buildList {
                        addAll(record.refused)
                        removeAll(hashes)
                        addAll(hashes)
                    }
                } else {
                    record.refused
                },
            refusals = if (refused) record.refusals + (kind.key to count + 1) else record.refusals,
            decisions =
                decisions.entries
                    .toList()
                    .takeLast(MAX_DECISIONS)
                    .associate { it.key to it.value }
        )
    }

    private fun again(
        kind: SessionText,
        findings: TextFindings,
        client: String,
        unreadable: List<String>
    ): Decision {
        val count = findings.blocking.size + unreadable.size
        val list =
            list(
                buildList {
                    addAll(unreadable)
                    addAll(findings.blocking.map { it.toString() })
                    addAll(findings.notes.map { it.toString() })
                }
            )
        return if (kind == SessionText.POST && client != CODEX) {
            Decision.Ask(
                "code-slop: the agent sends this ${kind.noun} again, which the writing rules find problems in or " +
                    "code-slop cannot read ($count):\n$list\n" + asked(client)
            )
        } else {
            Decision.Allow(
                "code-slop let the ${kind.noun} through, which it refused before, with these findings of the writing " +
                    "rules:\n$list",
                user =
                    "code-slop: a ${kind.noun} of the agent went through with findings that code-slop refused before " +
                        "($count):\n$list"
            )
        }
    }

    private fun asked(client: String): String =
        if (client == PI) {
            "pi asks the user whether the call may run, and without a UI it runs the call with this note."
        } else {
            "Claude Code asks the user whether the call may run. Where nobody can answer, as in claude -p, Claude " +
                "Code refuses the call, and the text needs a rewrite or the HTML comment `<!-- $exemption -->`."
        }

    private fun refusal(
        kind: SessionText,
        findings: TextFindings,
        client: String,
        unreadable: List<String>
    ): String {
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
        val unchanged = if (kind == SessionText.REPORT) "with the lines of these findings unchanged" else "unchanged"
        return "code-slop refused this ${kind.noun}, because " + problems.joinToString("\nAlso, ") + notes + rewrite +
            "\nRewrite the ${kind.noun} and send it again. For a justified case, add the HTML comment " +
            "`<!-- $exemption -->` to the text. If the ${kind.noun} is right as it is, send it again $unchanged. " +
            then(kind, client)
    }

    private fun then(
        kind: SessionText,
        client: String
    ): String =
        when {
            kind != SessionText.POST -> {
                "It then goes through with a note."
            }

            client == CODEX -> {
                "Codex then runs the call with the findings as a note."
            }

            client == PI -> {
                "pi then asks the user whether the call may run, and runs it with a note without a UI."
            }

            else -> {
                "Claude Code then asks the user whether the call may run. Where nobody can answer, as in claude -p, " +
                    "it refuses the call, and the text needs a rewrite or the HTML comment."
            }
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

    // ADR-019 the hash of the blocking findings with the text of their lines, which an answer after a report keeps
    private fun same(
        kind: SessionText,
        texts: List<Text>,
        findings: TextFindings,
        unreadable: List<String>
    ): String {
        val lines = texts.associate { it.label to it.body.lines() }
        val found =
            findings.blocking.map { finding ->
                val line = finding.line?.let { lines[finding.path]?.getOrNull(it - 1) }
                listOf(finding.path, finding.message, line.orEmpty()).joinToString("\u0000")
            }
        return digest(
            buildList {
                add(FINDINGS)
                add(kind.key)
                addAll(found.sorted())
                addAll(unreadable)
            }
        )
    }

    private fun hash(
        kind: SessionText,
        texts: List<Text>,
        unreadable: List<String>
    ): String =
        digest(
            buildList {
                add(kind.key)
                for (text in texts) {
                    add(text.label)
                    add(text.body)
                }
                addAll(unreadable)
            }
        )

    private companion object {
        const val MAX_DECISIONS = 20
        const val FINDINGS = "findings"
        const val ALLOW = "allow"
        const val DENY = "deny"
        const val AGAIN = "again"
        const val CODEX = "codex"
        const val PI = "pi"
    }
}

private fun digest(parts: List<String>): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(parts.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }
