package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.ExemptionExample
import java.nio.file.Path

/**
 * The question of `no-deferred-work` about the passages of a reply or of the report of a subagent that name a later
 * time or open work (ADR 019). Its Stop guard keeps a state of its own, apart from the other guards (ADR 018).
 */
object DeferredWorkQuestion {
    private const val RULE = "no-deferred-work"

    /**
     * The guard of the question about a text of [kind] of the session [sessionId] in the repository with the common Git
     * directory [commonDir]. A report has a state for each subagent [agent].
     */
    fun guard(
        commonDir: Path,
        config: Config,
        kind: SessionText,
        sessionId: String?,
        agent: String
    ): StopGuard {
        val reply = kind == SessionText.REPLY
        val subject = "your ${kind.noun}"
        val end =
            if (reply) {
                "say so in one line, and end the turn."
            } else {
                "say so in one line at the end of the report. With each of these answers, give the whole report " +
                    "again, since your last message is the report."
            }
        val exemption = ExemptionExample(config).directive(RULE)
        val question =
            StopGuard.Question(
                block = "$subject names a later time or open work in these passages",
                ask =
                    "If one of these passages leaves work of your task for later, do this work now, or name the " +
                        "reason: a decision or an action that only the user can make or do, a rule that forbids the " +
                        "step now, or an input that does not exist yet. If no passage leaves work of your task, $end " +
                        "The HTML comment `<!-- $exemption -->` directly above a passage exempts it, but an answer " +
                        "needs no comment.",
                ended =
                    if (reply) {
                        "the reply of the agent names a later time or open work in these passages"
                    } else {
                        "a subagent handed back its report with these passages, which name a later time or open work"
                    }
            )
        val name = if (reply) "$sessionId-reply" else "$sessionId-$agent-report"
        return StopGuard(StopGuard.stateFile(commonDir, name), StopGuard.maxBlocks(config), question = question)
    }

    /** The passages that the findings of `no-deferred-work` quote, without the name of the rule. */
    fun quotes(findings: TextFindings): List<String> = quotes(findings.deferred)

    /** The passages of [quotes] that name why a step waits, which the question skips in an answer to its block. */
    fun reasons(findings: TextFindings): List<String> = quotes(findings.reasons)

    private fun quotes(violations: List<Violation>): List<String> =
        violations.map { it.message.substringBeforeLast(" ($RULE: ") }.distinct()

    /** The [decision] of `TextGuard` on a report, joined with the decision [asked] of the question about it. */
    fun merged(
        decision: TextGuard.Decision,
        asked: StopGuard.Decision?
    ): TextGuard.Decision =
        when {
            asked is StopGuard.Decision.Block && decision is TextGuard.Decision.Deny -> {
                TextGuard.Decision.Deny(decision.reason + "\n\n" + asked.reason)
            }

            asked is StopGuard.Decision.Block -> {
                TextGuard.Decision.Deny(asked.reason)
            }

            asked is StopGuard.Decision.Allow && asked.message != null && decision is TextGuard.Decision.Allow -> {
                decision.copy(user = listOfNotNull(decision.user, asked.message).joinToString("\n"))
            }

            else -> {
                decision
            }
        }
}
