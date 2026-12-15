package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.ExemptionExample
import java.nio.file.Path

/**
 * Asks the agent about the passages of a reply or a subagent report in which `no-deferred-work` finds a later time or
 * open work (ADR 019). Its Stop guard keeps its own state file, apart from the other guards (ADR 018).
 */
object DeferredWorkQuestion {
    private const val RULE = "no-deferred-work"

    /**
     * The Stop guard that asks about a text of [kind] in session [sessionId], with its state file below the common Git
     * directory [commonDir]. A report has one state file for each subagent [agent].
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
                block = "you name a later time or open work in these passages of $subject",
                ask =
                    "If one of these passages leaves work of your task for later, do this work now, or name the " +
                        "reason: a decision or an action that only the user can make or do, a rule that forbids the " +
                        "step now, or an input that does not exist yet. If no passage leaves work of your task, $end " +
                        "The HTML comment `<!-- $exemption -->` directly above a passage exempts it, but an answer " +
                        "needs no comment.",
                ended =
                    if (reply) {
                        "the reply of the agent holds these passages with a later time or open work"
                    } else {
                        "a subagent handed back its report with these passages, in which the subagent names a later " +
                            "time or open work"
                    }
            )
        val name = if (reply) "$sessionId-reply" else "$sessionId-$agent-report"
        return StopGuard(StopGuard.stateFile(commonDir, name), StopGuard.maxBlocks(config), question = question)
    }

    /** The passages that the `no-deferred-work` findings quote, without the rule key. */
    fun quotes(findings: TextFindings): List<String> = quotes(findings.deferred)

    /**
     * The quoted passages in which the agent names why a step waits, which the question skips when the agent answers
     * its block.
     */
    fun reasons(findings: TextFindings): List<String> = quotes(findings.reasons)

    private fun quotes(violations: List<Violation>): List<String> =
        violations.map { it.message.substringBeforeLast(" ($RULE: ") }.distinct()

    /** Joins the `TextGuard` [decision] on a report with the decision [asked] of the question about the report. */
    fun merged(
        decision: TextGuard.Decision,
        asked: StopGuard.Decision?
    ): TextGuard.Decision =
        when (asked) {
            is StopGuard.Decision.Block if decision is TextGuard.Decision.Deny -> {
                TextGuard.Decision.Deny(decision.reason + "\n\n" + asked.reason)
            }

            is StopGuard.Decision.Block -> {
                TextGuard.Decision.Deny(asked.reason)
            }

            is StopGuard.Decision.Allow if asked.message != null && decision is TextGuard.Decision.Allow -> {
                decision.copy(user = listOfNotNull(decision.user, asked.message).joinToString("\n"))
            }

            else -> {
                decision
            }
        }
}
