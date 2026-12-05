package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.util.Git
import java.time.Duration
import java.time.Instant

/**
 * Whether the subagents that the hooks of the session of Claude Code witnessed make a review of its kind (ADR 016). A
 * subagent belongs to the review when its brief fills a brief of [Briefs] with the line of the run of the review, and
 * its result is in no other record. The findings of the report are those that the disprovers confirmed, by their IDs
 * and severities, and the verifier gives the states of a verification pass. Another client passes the brief or the
 * result to no hook, so its record is unwitnessed.
 */
class WitnessCheck(
    private val store: RecordStore,
    private val limits: ReviewConfig,
    private val env: Map<String, String>
) {
    /** The subagents of the witness, its client, session, cost, and the states of a verifier, or the violations. */
    data class Result(
        val subagents: List<Subagent> = emptyList(),
        val client: String? = null,
        val session: String? = null,
        val cost: Cost = Cost.UNKNOWN,
        /** The state of each finding of the previous record that the verifier gave, or null without a verifier. */
        val states: Map<String, String>? = null,
        val violations: List<Violation> = emptyList()
    )

    fun check(
        kind: String,
        run: Briefs.Run,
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
                .flatMap { stored -> stored.subagents.map { it.call to stored.id } }
                .toMap()
        val reasons = record.subagents.associateWith { reason(it, run, used) }
        val candidates = reasons.filterValues { it == null }.keys.toList()
        val reviewers = candidates.filter { Briefs.REVIEWER in it.roles }
        val disprovers = candidates.filter { Briefs.DISPROVER in it.roles }
        val verifiers = candidates.filter { Briefs.VERIFIER in it.roles }
        val verifier = verifiers.maxByOrNull { it.end.orEmpty() }
        val problems =
            when (kind) {
                ReviewRecord.FULL -> full(reviewers, disprovers) + confirmed(disprovers, findings)
                ReviewRecord.SHORT -> short(reviewers, disprovers) + confirmed(disprovers, findings)
                else -> verified(verifier, findings, previous)
            }
        val subagents =
            if (kind ==
                ReviewRecord.VERIFY
            ) {
                listOfNotNull(verifier)
            } else {
                (reviewers + disprovers).distinct()
            }
        val states = verifier?.states.orEmpty().takeIf { kind == ReviewRecord.VERIFY }
        return if (problems.isEmpty()) {
            Result(subagents, "claude", session, cost(subagents), states)
        } else {
            val range = "run ${run.id}, ${run.base.take(SHORT)}..${run.target.take(SHORT)}"
            val left = reasons.mapNotNull { (agent, reason) -> reason?.let { "${agent.agent ?: agent.call}: $it" } }
            val dropped = left.takeLast(MAX_DROPPED).map { "The witness leaves out the subagent $it." }
            Result(
                violations =
                    (problems.map { "$it ($range)." } + dropped).map {
                        Violation(
                            "session $session",
                            null,
                            it
                        )
                    }
            )
        }
    }

    private fun reason(
        agent: Subagent,
        run: Briefs.Run,
        used: Map<String, String>
    ): String? {
        val named = agent.run
        return when {
            agent.call.isEmpty() -> "the hooks saw its end and not its start"
            agent.result == null -> "it has no result yet"
            agent.roles.isEmpty() -> "its prompt is not the full text of a brief of references/briefs.md"
            named == null -> "its brief has no line of the run"
            named.id != run.id -> "its brief names the run ${named.id}"
            !agent.belongsTo(run) -> "its brief names the range ${named.base}..${named.target}"
            agent.call in used -> "the record ${used[agent.call]} holds its result"
            else -> null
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
                areas.size < 2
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
        if (disprovers.isEmpty()) return emptyList()
        val problems = mutableListOf<String>()
        val confirmed = linkedMapOf<String, String>()
        disprovers
            .flatMap { it.verdicts.orEmpty().entries }
            .groupBy({ it.key }, { it.value })
            .forEach { (id, verdicts) ->
                val verdict = verdicts.distinct().singleOrNull()
                when (verdict) {
                    null -> problems += "The disprovers give $id the verdicts ${verdicts.distinct().joinToString()}"
                    Subagent.REFUTED -> Unit
                    Subagent.CONFIRMED -> problems += "The disprover confirms $id without a severity"
                    else -> confirmed[id] = verdict
                }
            }
        for (finding in findings) {
            val ids = finding.ids.filter { it in confirmed }
            when {
                ids.isEmpty() -> {
                    problems += "${finding.id} names no finding that a disprover confirmed in its line Areas"
                }

                ids.none { confirmed[it] == finding.severity } -> {
                    val verdicts = ids.joinToString { "$it as ${confirmed[it]}" }
                    problems += "${finding.id} is ${finding.severity}, and the disprovers confirmed $verdicts"
                }
            }
        }
        for ((id, severity) in confirmed) {
            val named = findings.filter { id in it.ids }.map { it.id }
            when {
                named.isEmpty() -> problems += "The disprovers confirmed $id as $severity, and no finding names it"
                named.size > 1 -> problems += "The line Areas of ${named.joinToString()} names $id"
            }
        }
        return problems
    }

    private fun verified(
        verifier: Subagent?,
        findings: List<Finding>,
        previous: ReviewRecord?
    ): List<String> {
        val verdicts = verifier?.states.orEmpty()
        val reported = findings.associate { it.id to it.state }
        val old = previous?.findings.orEmpty()
        val unstated = old.filter { it.blocks && it.id !in verdicts }.map { it.id }
        val added = findings.count { finding -> old.none { it.id == finding.id } }
        return when {
            verifier == null -> {
                listOf("A verification pass needs a verifier, and the session has none")
            }

            unstated.isNotEmpty() -> {
                listOf("The verifier states no verdict of ${unstated.joinToString()}")
            }

            verdicts.any { (id, state) -> reported[id] != state } -> {
                listOf("The report gives other states than the verifier: $verdicts")
            }

            added != (verifier.added ?: 0) -> {
                listOf("The report has $added new findings, and the verifier ${verifier.added ?: 0}")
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
        private const val MAX_DROPPED = 20
        private const val NO_WITNESS =
            "refuses a record without a witness, and no session of Claude Code ran this command"
    }
}
