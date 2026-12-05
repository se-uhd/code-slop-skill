package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.util.Git
import java.time.Duration
import java.time.Instant

/**
 * Whether the subagents that the hooks of the session witnessed make a review of its kind (ADR 016). The session is
 * the one of Claude Code in `CLAUDE_CODE_SESSION_ID`. A subagent belongs to the review when its brief fills a brief of
 * [Briefs], names the base and the head, and has a result that no other record used. A full review needs reviewers
 * of two or more areas and a disprover, a short review a reviewer and a disprover, also both in one subagent, and a
 * verification pass a verifier. The findings of the report are those that the disprovers confirmed, or the states that
 * the verifier gave. Another client passes the brief or the result to no hook, so its record is unwitnessed.
 */
class WitnessCheck(
    private val store: RecordStore,
    private val limits: ReviewConfig,
    private val env: Map<String, String>
) {
    /** The subagents of the witness, its client, session, and cost, or the violations that refuse the record. */
    data class Result(
        val subagents: List<Subagent> = emptyList(),
        val client: String? = null,
        val session: String? = null,
        val cost: Cost = Cost.UNKNOWN,
        val violations: List<Violation> = emptyList()
    )

    fun check(
        review: RecordWriter.Review,
        names: List<String>,
        findings: List<Finding>,
        previous: ReviewRecord? = null
    ): Result {
        val session = env[CLAUDE_SESSION]?.takeIf { it.isNotBlank() } ?: return unwitnessed()
        val root = store.root
        val record = Session(Session.stateDir(Git.commonDir(root) ?: root.resolve(".git")), session).read()
        val used =
            store
                .all()
                .first
                .filter { it.session == session }
                .flatMap {
                    it.subagents.map(
                        Subagent::call
                    )
                }.toSet()
        val candidates =
            record.subagents.filter { agent ->
                agent.call.isNotEmpty() && agent.call !in used && agent.result != null && names.all(agent::names)
            }
        val reviewers = candidates.filter { Briefs.REVIEWER in it.roles }
        val disprovers = candidates.filter { Briefs.DISPROVER in it.roles }
        val verifiers = candidates.filter { Briefs.VERIFIER in it.roles }
        val problems =
            when (review.kind) {
                ReviewRecord.FULL -> full(reviewers, disprovers) + confirmed(disprovers, findings)
                ReviewRecord.SHORT -> short(reviewers, disprovers) + confirmed(disprovers, findings)
                else -> verified(verifiers, findings, previous)
            }
        val range = names.joinToString("..") { it.take(SHORT) }
        val subagents = if (review.kind == ReviewRecord.VERIFY) verifiers else (reviewers + disprovers).distinct()
        return if (problems.isEmpty()) {
            Result(subagents, "claude", session, cost(subagents))
        } else {
            Result(violations = problems.map { Violation("session $session", null, "$it ($range).") })
        }
    }

    private fun unwitnessed(): Result =
        if (limits.witnessed) {
            Result(violations = listOf(Violation("[review] witnessed", null, NO_WITNESS)))
        } else {
            Result()
        }

    private fun full(
        reviewers: List<Subagent>,
        disprovers: List<Subagent>
    ): List<String> {
        val areas = reviewers.mapNotNull { it.roles[Briefs.REVIEWER] }.distinct()
        return listOfNotNull(
            "A full review needs reviewers of two or more areas, and the session has ${areas.size}".takeIf {
                areas.size <
                    2
            },
            "A full review needs a disprover, and the session has none".takeIf { disprovers.isEmpty() }
        )
    }

    private fun short(
        reviewers: List<Subagent>,
        disprovers: List<Subagent>
    ): List<String> =
        listOfNotNull(
            "A short review needs a reviewer, and the session has none".takeIf { reviewers.isEmpty() },
            "A short review needs a disprover, and the session has none".takeIf { disprovers.isEmpty() }
        )

    private fun confirmed(
        disprovers: List<Subagent>,
        findings: List<Finding>
    ): List<String> {
        val confirmed = disprovers.sumOf { it.confirmed ?: 0 }
        return listOfNotNull(
            "The report has ${findings.size} findings, and the disprovers confirmed $confirmed".takeIf {
                disprovers.isNotEmpty() && confirmed != findings.size
            }
        )
    }

    private fun verified(
        verifiers: List<Subagent>,
        findings: List<Finding>,
        previous: ReviewRecord?
    ): List<String> {
        val verifier = verifiers.filter { it.states != null }.maxByOrNull { it.end.orEmpty() }
        val verdicts = verifier?.states.orEmpty()
        val reported = findings.associate { it.id to it.state }
        val old =
            previous
                ?.findings
                ?.map { it.id }
                .orEmpty()
                .toSet()
        val added = findings.count { it.id !in old }
        return when {
            verifier == null -> {
                listOf(
                    "A verification pass needs a verifier with its verdicts, and the session has none"
                )
            }

            verdicts.any { (id, state) ->
                reported[id] != state
            } -> {
                listOf("The report gives other states than the verifier: $verdicts")
            }

            added != (verifier.added ?: 0) -> {
                listOf(
                    "The report has $added new findings, and the verifier ${verifier.added ?: 0}"
                )
            }

            else -> {
                emptyList()
            }
        }
    }

    private fun cost(subagents: List<Subagent>): Cost {
        val starts = subagents.mapNotNull { it.start?.let(Instant::parse) }
        val ends = subagents.mapNotNull { it.end?.let(Instant::parse) }
        val minutes =
            if (starts.size == subagents.size && ends.size == subagents.size && subagents.isNotEmpty()) {
                val seconds = Duration.between(starts.min(), ends.max()).seconds
                (seconds + SECONDS - 1) / SECONDS
            } else {
                null
            }
        val tokens = subagents.mapNotNull { it.tokens }.takeIf { it.isNotEmpty() }?.sum()
        return Cost(subagents.size, minutes, tokens)
    }

    companion object {
        /** The variable in which Claude Code passes the ID of the session to a shell command. */
        const val CLAUDE_SESSION = "CLAUDE_CODE_SESSION_ID"
        private const val SHORT = 12
        private const val SECONDS = 60L
        private const val NO_WITNESS =
            "refuses a record without a witness, and no session of Claude Code ran this command"
    }
}
