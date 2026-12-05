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
 * and severities, and the verifier gives the states of a verification pass. Codex and pi pass the brief or the result
 * to no hook, so their records are unwitnessed, and a command outside a session of these clients records nothing.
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

    private class Claim(
        val kind: String,
        val run: Briefs.Run,
        val findings: List<Finding>,
        val previous: ReviewRecord?,
        val areas: List<String>
    )

    /** The witness of a review of [kind] in [run] whose changed files need the [areas]. */
    fun check(
        kind: String,
        run: Briefs.Run,
        findings: List<Finding>,
        previous: ReviewRecord?,
        areas: List<String>
    ): Result {
        val client =
            CLIENTS.firstNotNullOfOrNull { (variable, name) ->
                env[variable]?.takeIf { it.isNotBlank() }?.let {
                    name to
                        it
                }
            }
        return when {
            client == null -> Result(violations = listOf(Violation("review-record", null, NO_CLIENT)))
            client.first == CLAUDE -> witnessed(Claim(kind, run, findings, previous, areas), client.second)
            else -> unwitnessed(client.first, client.second)
        }
    }

    private fun witnessed(
        claim: Claim,
        session: String
    ): Result {
        val kind = claim.kind
        val run = claim.run
        val findings = claim.findings
        val areas = claim.areas
        val reasons = reasons(session, run)
        val candidates = reasons.filterValues { it == null }.keys.toList()
        val reviewers = candidates.filter { Briefs.REVIEWER in it.roles }
        val disprovers = candidates.filter { Briefs.DISPROVER in it.roles }
        val verifier = candidates.filter { Briefs.VERIFIER in it.roles }.maxByOrNull { it.end.orEmpty() }
        val problems =
            when (kind) {
                ReviewRecord.FULL -> full(reviewers, disprovers, areas) + confirmed(disprovers, findings)
                ReviewRecord.SHORT -> short(reviewers, disprovers, areas) + confirmed(disprovers, findings)
                else -> verified(verifier, findings, claim.previous)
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
            Result(subagents, CLAUDE, session, cost(subagents), states)
        } else {
            val range = "run ${run.id}, ${run.base.take(SHORT)}..${run.target.take(SHORT)}"
            val left = reasons.mapNotNull { (agent, reason) -> reason?.let { "${agent.agent ?: agent.call}: $it" } }
            val dropped = left.takeLast(MAX_DROPPED).map { "The witness leaves out the subagent $it." }
            val messages = problems.map { "$it ($range)." } + dropped
            Result(violations = messages.map { Violation("session $session", null, it) })
        }
    }

    private fun reasons(
        session: String,
        run: Briefs.Run
    ): Map<Subagent, String?> {
        val root = store.root
        val record = Session(Session.stateDir(Git.commonDir(root) ?: root.resolve(".git")), session).read()
        val used =
            store
                .all()
                .first
                .filter { it.session == session }
                .flatMap { stored -> stored.subagents.map { it.call to stored.id } }
                .toMap()
        return record.subagents.associateWith { reason(it, run, used) }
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
            agent.messages.isNotEmpty() -> "the main agent sent it a message, so its result is not its own"
            agent.call in used -> "the record ${used[agent.call]} holds its result"
            else -> null
        }
    }

    private fun unwitnessed(
        client: String,
        session: String
    ): Result =
        if (limits.witnessed) {
            Result(
                violations = listOf(Violation("[review] witnessed", null, "refuses a record of $client, $NO_WITNESS"))
            )
        } else {
            Result(client = client, session = session)
        }

    private fun full(
        reviewers: List<Subagent>,
        disprovers: List<Subagent>,
        areas: List<String>
    ): List<String> {
        val single = reviewers.mapNotNull { ReviewAreas.named(it.roles[Briefs.REVIEWER].orEmpty()).singleOrNull() }
        val missing = areas - single.toSet()
        val areasMessage =
            "A full review needs a reviewer of each of the areas ${areas.joinToString()} of the changed files, and " +
                "the session has none of ${missing.joinToString()}"
        return listOfNotNull(
            "A full review needs a reviewer, and the session has none".takeIf { reviewers.isEmpty() },
            areasMessage.takeIf { missing.isNotEmpty() },
            "A full review needs a disprover, and the session has none".takeIf { disprovers.isEmpty() }
        )
    }

    private fun short(
        reviewers: List<Subagent>,
        disprovers: List<Subagent>,
        areas: List<String>
    ): List<String> {
        val named = reviewers.flatMap { ReviewAreas.named(it.roles[Briefs.REVIEWER].orEmpty()) }.toSet()
        val missing = areas - named
        val areasMessage =
            "The reviewer of a short review checks the areas ${areas.joinToString()} of the changed files, and no " +
                "reviewer names ${missing.joinToString()}"
        return listOfNotNull(
            "A short review needs a reviewer, and the session has none".takeIf { reviewers.isEmpty() },
            areasMessage.takeIf { reviewers.isNotEmpty() && missing.isNotEmpty() },
            "A short review needs a disprover, and the session has none".takeIf { disprovers.isEmpty() }
        )
    }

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
        return problems + matched(confirmed, findings, "the disprovers confirmed")
    }

    private fun matched(
        expected: Map<String, String>,
        findings: List<Finding>,
        source: String
    ): List<String> {
        val problems = mutableListOf<String>()
        for (finding in findings) {
            val ids = finding.ids.filter { it in expected }
            when {
                ids.isEmpty() -> {
                    problems += "${finding.id} names in its line Areas no finding that $source"
                }

                ids.none { expected[it] == finding.severity } -> {
                    val severities = ids.joinToString { "$it as ${expected[it]}" }
                    problems += "${finding.id} is ${finding.severity}, and $source $severities"
                }
            }
        }
        for ((id, severity) in expected) {
            val named = findings.filter { id in it.ids }.map { it.id }
            when {
                named.isEmpty() -> {
                    problems +=
                        "${source.replaceFirstChar(Char::uppercase)} $id as $severity, and no finding names it"
                }

                named.size > 1 -> {
                    problems += "The line Areas of ${named.joinToString()} names $id"
                }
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
        val added = findings.filter { finding -> old.none { it.id == finding.id } }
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

            else -> {
                matched(verifier.added.orEmpty(), added, "the verifier found")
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

        /** The variables in which Codex and pi pass the ID of the session or thread to a shell command. */
        const val CODEX_SESSION = "CODEX_THREAD_ID"
        const val PI_SESSION = "PI_SESSION_ID"

        /** The variables that a session of Claude Code, Codex, or pi passes to a shell command. */
        val SESSIONS = listOf(CLAUDE_SESSION, CODEX_SESSION, PI_SESSION)
        private const val CLAUDE = "claude"
        private val CLIENTS = listOf(CLAUDE_SESSION to CLAUDE, CODEX_SESSION to "codex", PI_SESSION to "pi")
        private const val NO_CLIENT =
            "records only in a session of Claude Code, Codex, or pi, which pass CLAUDE_CODE_SESSION_ID, " +
                "CODEX_THREAD_ID, or PI_SESSION_ID to a shell command, and none of them is set"
        private const val SHORT = 12
        private const val SECONDS = 60L
        private const val MAX_DROPPED = 20
        private const val NO_WITNESS = "which passes the subagents to no hook, so the record has no witness"
    }
}
