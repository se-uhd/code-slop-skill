package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.ReviewRequirement
import java.nio.file.Path
import java.time.Clock

/**
 * The commands that plan and write review records (ADR 009). `show-review-plan` prints the plan of a review, and
 * `write-review-record` writes the record of a review from its report ([RecordWriter]). The repository of [root] must
 * require the records by the rule of the push guard ([ReviewRequirement.applies]), because only the push check reads
 * them.
 */
class Recorder(
    private val root: Path,
    private val clock: Clock = Clock.systemUTC()
) {
    private val trees = Trees(root)
    private val store = RecordStore(trees)

    /** The outcome of `write-review-record`: the ID of the new record or null, and the result with the reasons. */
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
     * The plan of a review from [base] to [head] after the record [previous]: its target, the changed lines without
     * exempt changes, counted as for `write-review-record` ([RecordWriter.scope]), the review type that they call for,
     * a follow-up below the limit with [previous], and the rule categories that the changed files need.
     */
    fun plan(
        base: String,
        head: String,
        previous: String? = null
    ): Plan {
        val range = ReviewRange(trees, base, head)
        val from = range.base?.tree
        val target = range.target
        val record = previous?.let { (store.read(it) as? RecordStore.Valid)?.record }
        return when {
            from == null || target == null -> {
                val wrong = if (from == null) "--base $base" else "--head $head"
                failed(UNKNOWN_COMMIT, "$wrong is not a commit in $root.")
            }

            previous != null && record == null -> {
                failed(UNUSABLE_PREVIOUS, "The record $previous cannot be used.")
            }

            else -> {
                plan(checkNotNull(range.planned), from, target, record)
            }
        }
    }

    private fun plan(
        range: String,
        from: String,
        target: String,
        record: ReviewRecord?
    ): Plan {
        val config = Config.committed(root)
        val limits = ReviewConfig(config)
        val scope = RecordWriter(trees, store, config, clock).scope(from, target, record)
        val kind =
            when {
                scope.lines >= limits.shortLines -> ReviewRecord.FULL
                record != null -> ReviewRecord.FOLLOW_UP
                else -> ReviewRecord.SHORT
            }
        val lines =
            listOf(
                "target: $range",
                "lines: ${scope.lines}",
                "type: $kind",
                "categories: ${scope.categories.joinToString().ifEmpty { "none" }}"
            )
        return Plan(lines, CheckResult())
    }

    private fun failed(
        kind: String,
        reason: String
    ): Plan = Plan(emptyList(), CheckResult(failures = listOf(row(kind, reason))))

    /** Writes the record of [review], or names why it cannot. */
    fun record(review: RecordWriter.Review): Outcome {
        val required = ReviewRequirement.applies(root)
        if (!required) return Outcome(null, CheckResult(notes = listOf(row(NOT_REQUIRED_KIND, NOT_REQUIRED))))
        return RecordWriter(trees, store, Config.committed(root), clock).write(review)
    }

    private companion object {
        const val UNKNOWN_COMMIT = "unknown-commit"
        const val UNUSABLE_PREVIOUS = "unusable-previous-record"
        const val NOT_REQUIRED_KIND = "review-records-not-required"
        const val NOT_REQUIRED =
            "Neither the configuration of HEAD in a worktree nor that of the upstream commit of a worktree or of the " +
                "default branch of a remote sets [review] required = true. A push does not need review records, " +
                "and write-review-record wrote none."
    }
}
