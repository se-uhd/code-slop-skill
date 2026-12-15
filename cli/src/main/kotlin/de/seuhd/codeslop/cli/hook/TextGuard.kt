package de.seuhd.codeslop.cli.hook

import java.security.MessageDigest

/**
 * Decides on the texts that a tool call is about to post or to hand to another agent (docs/design.md). It refuses a
 * text once when the text has blocking findings or code-slop cannot read it. The same text passes the next time: a post
 * after the user agrees, where the client can ask, and a brief or a report with a note. A report also passes when it
 * changes only lines without blocking findings. At most [maxRefusals] refusals of one text kind follow a prompt. The
 * session record keeps the hashes, the counts, and the outcome of each call by its `tool_use_id` and texts.
 * [exemption] is the exemption comment of the repository, which a message offers only when code-slop reads each text.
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
     * The decision on [texts] of [kind] with [findings], for the call [toolUseId] of the [client] `claude`, `codex`, or
     * `pi`, which can put a question to the user where [canAsk] holds ([HookEvent.canAsk]). [unreadable] holds the
     * reasons why code-slop cannot read some of the texts.
     */
    fun decide(
        kind: SessionText,
        texts: List<Text>,
        findings: TextFindings,
        client: String,
        toolUseId: String?,
        unreadable: List<String> = emptyList(),
        canAsk: Boolean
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
            DENY -> Decision.Deny(refusal(kind, findings, client, unreadable, canAsk))
            AGAIN -> again(kind, findings, client, unreadable, canAsk)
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
        unreadable: List<String>,
        canAsk: Boolean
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
        return if (kind == SessionText.POST && canAsk) {
            Decision.Ask(
                "code-slop: the agent sends this ${kind.noun} again, although the writing rules find problems in it " +
                    "or code-slop cannot read it ($count):\n$list\n" + asked(client, unreadable.isEmpty())
            )
        } else {
            Decision.Allow(
                "code-slop refused this ${kind.noun} before and lets it through now, with these findings of the " +
                    "writing rules:\n$list",
                user =
                    "code-slop: the agent sent a ${kind.noun} that code-slop had refused, and it went through with " +
                        "these findings ($count):\n$list"
            )
        }
    }

    private fun asked(
        client: String,
        readable: Boolean
    ): String {
        val way =
            if (readable) {
                "the text needs a rewrite or the HTML comment `<!-- $exemption -->`"
            } else {
                "the command needs the text in the command line or in a file that exists before the call, such as " +
                    "`gh pr comment <n> --body-file <file>`"
            }
        return if (client == PI) {
            "pi asks the user whether the call may run."
        } else {
            "Claude Code asks the user whether the call may run. Where nobody can answer, as in claude -p, Claude " +
                "Code refuses the call, and $way."
        }
    }

    private fun refusal(
        kind: SessionText,
        findings: TextFindings,
        client: String,
        unreadable: List<String>,
        canAsk: Boolean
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
                "\nRewrite the ${kind.noun} and send it again. For a justified case, add the HTML comment " +
                    "`<!-- $exemption -->` to the text."
            } else {
                "\nPut the text in the command line or in a file that exists before the call, such as " +
                    "`gh pr comment <n> --body-file <file>`, and send the command again. An exemption comment cannot " +
                    "change this refusal, because code-slop cannot read the text."
            }
        val unchanged = if (kind == SessionText.REPORT) "with the lines of these findings unchanged" else "unchanged"
        return "code-slop refused this ${kind.noun}, because " + problems.joinToString("\nAlso, ") + notes + rewrite +
            " If the ${kind.noun} is right as it is, send it again $unchanged. " + then(kind, client, canAsk)
    }

    private fun then(
        kind: SessionText,
        client: String,
        canAsk: Boolean
    ): String =
        when {
            kind != SessionText.POST -> {
                "It then goes through with a note."
            }

            !canAsk && client == PI -> {
                "pi without a UI then runs the call with the findings as a note."
            }

            !canAsk -> {
                "Codex then runs the call with the findings as a note."
            }

            client == PI -> {
                "pi then asks the user whether the call may run."
            }

            else -> {
                "Claude Code then asks the user whether the call may run. Where nobody can answer, as in claude -p, " +
                    "it refuses the call, which then needs one of the changes above."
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

    // ADR-019 the hash of the blocking findings and their lines, which stays the same when a report adds an answer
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
        const val PI = "pi"
    }
}

private fun digest(parts: List<String>): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(parts.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }
