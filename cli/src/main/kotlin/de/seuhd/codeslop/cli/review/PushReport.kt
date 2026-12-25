package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row

/**
 * The decision of `check-push` on the tip of a push to [ref] or of a range (ADR 027). An open finding of a record that
 * ends at the tree of the tip refuses the push, unless a later record names that record with `--previous`. Otherwise a
 * record that starts at a tree of the remote, ends at the tree of the tip, and has no open finding passes the push, and
 * so does a change from a tree of the remote to the tip that holds only exempt changes. Else the output gives the
 * command for a short or a full review, by the changed lines.
 */
class PushReport(
    private val trees: Trees,
    private val ref: String,
    private val review: ReviewConfig,
    private val exempt: ExemptChanges
) {
    /**
     * The rows for the pushed commit [tip]. [starts] holds at least one commit of the remote, or the empty tree, where
     * a record may start.
     */
    fun report(
        tip: String,
        starts: List<String>,
        records: List<ReviewRecord>
    ): CheckResult {
        val tree = checkNotNull(trees.tree(tip))
        val bases = starts.associateWith { checkNotNull(trees.tree(it)) }
        val ending = records.filter { ends(it, tree) }
        val continued = ending.mapNotNull { it.previous }.toSet()
        val open =
            ending
                .filter { it.id !in continued }
                .flatMap { record -> record.issues.filter { it.open }.map { open(record, it) } }
        val covering =
            ending.firstOrNull { record ->
                record.base.tree in bases.values && record.issues.none { it.open }
            }
        return when {
            open.isNotEmpty() -> {
                CheckResult(issues = open)
            }

            covering != null -> {
                val id = RecordStore.short(covering.id)
                CheckResult(
                    notes = listOf(row(REVIEWED, "the review record $id (${covering.kind}) covers the push.", ref))
                )
            }

            bases.values.any { exempt.exempt(it, tree) } -> {
                CheckResult()
            }

            else -> {
                CheckResult(issues = listOf(uncovered(tip, tree, bases)))
            }
        }
    }

    // ADR-027 a commit of a reviewed working tree may add some of the untracked files that the review read
    private fun ends(
        record: ReviewRecord,
        tree: String
    ): Boolean =
        record.head.tree == tree ||
            (record.worktree && trees.matchesWithout(record.head.tree, tree, record.untracked))

    private fun open(
        record: ReviewRecord,
        issue: RecordIssue
    ): Issue {
        val place = "${issue.severity}, ${issue.places.joinToString()}, ${issue.title}"
        val message = "${issue.id} of the review record ${RecordStore.short(record.id)} is ${issue.state}: $place"
        val next =
            "Close it with a follow-up: review-rework ${record.id}, or after a rework of [review] short-lines = " +
                "${review.shortLines} changed lines or more, with a full review: review-diff --previous ${record.id}"
        return Issue(ref, null, "$message. $next", kind = OPEN_ISSUE)
    }

    private fun uncovered(
        tip: String,
        tree: String,
        bases: Map<String, String>
    ): Issue {
        val [base, lines] =
            bases
                .map { [base, from] ->
                    base to exempt.reviewed(from, tree).values.sum()
                }.minBy { it.second }
        val kind = if (lines < review.shortLines) "a short review" else "a full review"
        val from = if (base == trees.emptyTree) ReviewRange.EMPTY else base
        return Issue(
            ref,
            null,
            "no review record covers the change to ${tip.take(SHORT)} (${trees.subject(tip)}). Run $kind of $lines " +
                "changed ${if (lines == 1) "line" else "lines"}: review-diff $from..$tip",
            kind = UNCOVERED
        )
    }

    private companion object {
        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        const val SHORT = 12
        const val UNCOVERED = "commit-without-review-record"
        const val OPEN_ISSUE = "open-issue"
        const val REVIEWED = "reviewed-push"
    }
}
