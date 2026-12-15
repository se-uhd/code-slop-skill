package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.ReviewHooks
import de.seuhd.codeslop.cli.hook.ReviewRequirement
import java.nio.file.Path
import java.time.Clock

/**
 * The `review-record` command (ADR 016). It writes the record of a review from its report and the witness of its
 * subagents ([RecordWriter]), and changes the state of a finding with `--accepted` and `--fixed`. The repository of
 * [root] must require the records by the rule of the push guard ([ReviewHooks.applies]), with the configuration of
 * HEAD, because only the push check reads them.
 */
class Recorder(
    private val root: Path,
    private val env: Map<String, String> = System.getenv(),
    private val clock: Clock = Clock.systemUTC()
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)

    /** The outcome of `review-record`: the ID of the new record or null, and the result with the reasons. */
    data class Outcome(
        val id: String?,
        val result: CheckResult
    )

    /** The lines of a review plan, or the reasons why there is no plan. */
    data class Plan(
        val lines: List<String>,
        val result: CheckResult
    )

    /**
     * The plan of a review from [base] to [head]: the target that the run line of each brief names, and the changed
     * lines without exempt changes. It adds the changed lines of the chain of short reviews before it, the kind that
     * these line counts call for, and the areas that the changed files need.
     */
    fun plan(
        base: String,
        head: String
    ): Plan {
        val range = ReviewRange(trees, base, head)
        val from = range.base?.tree
        val target = range.target
        return if (from == null || target == null) {
            val wrong = if (from == null) "--base $base" else "--head $head"
            Plan(emptyList(), CheckResult(failures = listOf("$wrong is not a commit in $root.")))
        } else {
            val config = Config.committed(root)
            val limits = ReviewConfig(config)
            val scope = RecordWriter(trees, store, config, env, clock).scope(from, target)
            val chain = FixLimits(trees, store, limits).since(from, store.all().first)
            val kind = if (scope.lines + chain < limits.shortLines) ReviewRecord.SHORT else ReviewRecord.FULL
            val lines =
                listOf(
                    "target: $target",
                    "lines: ${scope.lines}",
                    "chain: $chain",
                    "kind: $kind",
                    "areas: ${scope.areas.joinToString().ifEmpty { "none" }}"
                )
            Plan(lines, CheckResult())
        }
    }

    /** Writes the record of [review], or names why it cannot. */
    fun record(review: RecordWriter.Review): Outcome {
        val required = ReviewHooks.applies(root, ReviewRequirement.committedFile(root, "HEAD"))
        if (!required) return Outcome(null, CheckResult(notes = listOf(NOT_REQUIRED)))
        return RecordWriter(trees, store, Config.committed(root), env, clock).write(review)
    }

    /**
     * Accepts the finding [findingId] of the record [id] with [reason] when a verification pass confirmed the
     * acceptance, or when the [maintainer] accepts it in a terminal outside an agent session. The record stores it.
     */
    fun accept(
        id: String,
        findingId: String,
        reason: String,
        maintainer: Boolean = false
    ): CheckResult =
        change(id, findingId) { record, finding ->
            when {
                reason.trim().split(WORDS).size < 2 -> {
                    refused(id, "$findingId needs a reason of at least two words.")
                }

                maintainer && WitnessCheck.SESSIONS.any { it in env } -> {
                    refused(id, "$findingId: $IN_SESSION")
                }

                !finding.acceptable && !maintainer -> {
                    refused(id, "$findingId: $UNCONFIRMED")
                }

                else -> {
                    val by = !finding.acceptable
                    val accepted =
                        finding.copy(
                            state = ReportFindings.ACCEPTED,
                            reason = reason.trim(),
                            maintainer = by
                        )
                    store.save(replace(record, accepted))
                    val who = if (by) " by the maintainer" else ""
                    CheckResult(notes = listOf("$findingId of $id is accepted$who."))
                }
            }
        }

    /** Names [commit] as the fix of the finding [findingId] of the record [id] for the next verification pass. */
    fun fix(
        id: String,
        findingId: String,
        commit: String
    ): CheckResult =
        change(id, findingId) { record, finding ->
            val fix = trees.commit(commit)
            val head = if (record.worktree) record.head.commit?.let { trees.commit("$it^") } else record.head.commit
            when {
                fix == null -> {
                    CheckResult(failures = listOf("$commit is not a commit in $root."))
                }

                head == null || fix == head || !trees.isAncestor(head, fix) -> {
                    refused(id, "$commit does not follow the reviewed head ${head?.take(SHORT)}.")
                }

                else -> {
                    store.save(replace(record, finding.copy(fixed = fix)))
                    val pass = "A verification pass closes it: adversarial-review-diff --previous $id."
                    CheckResult(notes = listOf("$findingId of $id names the fix ${fix.take(SHORT)}. $pass"))
                }
            }
        }

    private fun change(
        id: String,
        findingId: String,
        action: (ReviewRecord, RecordFinding) -> CheckResult
    ): CheckResult {
        val loaded = store.read(id)
        val record = (loaded as? RecordStore.Valid)?.record
        val finding = record?.findings?.firstOrNull { it.id == findingId }
        return when {
            loaded is RecordStore.Invalid -> CheckResult(failures = listOf("The review record $id ${loaded.reason}."))
            record == null || finding == null -> refused(id, "has no finding $findingId.")
            else -> action(record, finding)
        }
    }

    private fun refused(
        id: String,
        message: String
    ): CheckResult = CheckResult(violations = listOf(Violation(id, null, message)))

    private fun replace(
        record: ReviewRecord,
        finding: RecordFinding
    ): ReviewRecord = record.copy(findings = record.findings.map { if (it.id == finding.id) finding else it })

    private companion object {
        const val UNCONFIRMED =
            "no verification pass of this record confirmed the acceptance, so only the maintainer of the repository " +
                "can accept the finding, in a terminal outside an agent session. Ask the maintainer, or fix the " +
                "finding."
        const val IN_SESSION =
            "an acceptance by the maintainer works only in a terminal outside an agent session, where the maintainer " +
                "runs it. Ask the maintainer, or fix the finding."
        const val SHORT = 12
        private val WORDS = Regex("""\s+""")
        const val NOT_REQUIRED =
            "Neither the configuration of HEAD in a worktree nor that of the upstream commit of a worktree or of the " +
                "default branch of a remote sets [review] required = true, so a push does not need review records, " +
                "and review-record wrote none."
    }
}
