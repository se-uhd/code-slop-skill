package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.sha256
import java.nio.file.Files
import java.time.Clock
import java.time.Instant

/**
 * Writes the record of one review (ADR 027): the base and the head of its [ReviewRange], and the findings of the
 * report, whose section 1 must match the plan of the review ([ReportScope]). With a previous record, the record starts
 * at the base of that record and carries its findings with the status from the report. A short review and a follow-up
 * must have fewer than `[review] short-lines` changed lines, which leave out exempt changes and include the untracked
 * files of the working tree. A follow-up counts them from the tree that the previous review read ([scope]).
 */
class RecordWriter(
    private val trees: Trees,
    private val store: RecordStore,
    private val config: Config,
    private val clock: Clock
) {
    private val limits = ReviewConfig(config)
    private val exempt = ExemptChanges(trees, listOf(config))

    /** The number of changed lines in a review, and the rule categories that its changed files need. */
    data class Scope(
        val lines: Int,
        val categories: List<String>
    )

    /**
     * The scope of a review from the tree [base] to the commit or tree [target], without its exempt changes. When
     * [base] is the head of the [previous] record, the scope starts at the tree that the previous review read, with the
     * untracked files of a review of the working tree. Each of them takes its mode in [target].
     */
    fun scope(
        base: String,
        target: String,
        previous: ReviewRecord? = null
    ): Scope {
        val changed = exempt.reviewed(reviewed(base, target, previous), target)
        val categories = RuleCategories(TestFiles(trees.root, config), limits.instructions)
        return Scope(changed.values.sum(), categories.of(changed.keys))
    }

    private fun reviewed(
        base: String,
        target: String,
        previous: ReviewRecord?
    ): String {
        val untracked = previous?.takeIf { it.head.tree == base }?.untracked.orEmpty()
        if (untracked.isEmpty()) return base
        val entries = trees.entries(target)
        val files =
            untracked.map { [path, blob] ->
                Snapshots.File(path, entries[path]?.substringBefore(' ') ?: REGULAR_FILE, blob)
            }
        return trees.snapshots.withFiles(base, files) ?: base
    }

    /** A review to record: the report, the range from the base to the head, the kind, and the previous record. */
    data class Review(
        val report: String,
        val base: String,
        val head: String,
        val kind: String,
        val previous: String?
    )

    private class Refused(
        val kind: String,
        val reason: String
    ) : RuntimeException(reason)

    fun write(review: Review): Recorder.Outcome =
        try {
            store.locked { written(review) }
        } catch (e: Refused) {
            Recorder.Outcome(null, CheckResult(failures = listOf(row(e.kind, e.reason))))
        }

    private fun written(review: Review): Recorder.Outcome {
        if (review.kind !in ReviewRecord.KINDS) {
            fail(UNKNOWN_TYPE, "--type is one of ${ReviewRecord.KINDS.joinToString()}.")
        }
        if (review.kind == ReviewRecord.FOLLOW_UP && review.previous == null) fail(WITHOUT_PREVIOUS, PREVIOUS)
        if (review.kind == ReviewRecord.SHORT && review.previous != null) fail(SHORT_WITH_PREVIOUS, PREVIOUS)
        val text =
            runCatching { Files.readString(trees.root.resolve(review.report)) }.getOrNull()
                ?: fail(UNREADABLE_REPORT, "${review.report} cannot be read.")
        val report = ReportIssues.ofReport(text)
        val range = ReviewRange(trees, review.base, review.head)
        val base = range.base ?: fail(UNKNOWN_COMMIT, "--base ${review.base} is not a commit in ${trees.root}.")
        val head = range.head ?: fail(UNKNOWN_COMMIT, "--head ${review.head} is not a commit in ${trees.root}.")
        val previous =
            review.previous?.let {
                (store.read(it) as? RecordStore.Valid)?.record
                    ?: fail(UNUSABLE_PREVIOUS, "The record $it cannot be used.")
            }
        val target = checkNotNull(range.target)
        val [lines, categories] = scope(base.tree, target, previous)
        val problems = ReportScope.ofReport(text).problems(checkNotNull(range.planned), categories) + report.problems
        val start = previous?.base ?: base
        val id = store.newId(start.tree, head.tree)
        val [recorded, missing] = issues(id, report.issues, previous)
        val issues =
            buildList {
                addAll(problems.map { it.copy(path = review.report, message = "${it.message}.") })
                addAll(listOfNotNull(previous?.let { follows(it, base) }, overLimit(review.kind, lines)))
                addAll(missing)
            }
        return if (issues.isNotEmpty()) {
            Recorder.Outcome(null, CheckResult(issues = issues))
        } else {
            val record =
                ReviewRecord(
                    id = id,
                    kind = review.kind,
                    previous = previous?.id,
                    time = Instant.now(clock).toString(),
                    base = start,
                    head = head,
                    worktree = range.worktree,
                    untracked = range.untracked,
                    issues = recorded,
                    report = sha256(text)
                )
            store.write(record, text, checkNotNull(head.commit))
            Recorder.Outcome(id, CheckResult())
        }
    }

    // ADR-027 a review with --previous continues the change of that record, so it starts at the head of the record
    private fun follows(
        previous: ReviewRecord,
        base: Node
    ): Issue? =
        Issue(
            previous.id,
            null,
            "ends at the tree ${previous.head.tree.take(SHORT)}, not at the base of this review.",
            kind = OTHER_TREE
        ).takeIf { previous.head.tree != base.tree }

    private fun overLimit(
        kind: String,
        lines: Int
    ): Issue? {
        val [name, row] =
            when (kind) {
                ReviewRecord.SHORT -> "a short review" to SHORT_OVER_LIMIT
                ReviewRecord.FOLLOW_UP -> "a follow-up" to FOLLOW_UP_OVER_LIMIT
                else -> return null
            }
        val previous = if (kind == ReviewRecord.FOLLOW_UP) " with --previous" else ""
        val message =
            "The change has $lines changed lines, and $name covers fewer than [review] short-lines = " +
                "${limits.shortLines}. Run a full review$previous."
        return Issue(TYPE, null, message, kind = row).takeIf { lines >= limits.shortLines }
    }

    private fun fail(
        kind: String,
        reason: String
    ): Nothing = throw Refused(kind, reason)

    private fun issues(
        id: String,
        report: List<ReportIssue>,
        previous: ReviewRecord?
    ): Pair<List<RecordIssue>, List<Issue>> {
        val old = previous?.issues.orEmpty()
        val known = old.map { it.id }.toSet()
        val created =
            report.filter { it.id !in known }.map {
                RecordIssue(it.id, it.title, it.severity, it.places, ReportIssues.OPEN)
            }
        val states = old.associate { issue -> issue.id to report.firstOrNull { it.id == issue.id }?.state }
        val missing =
            states.filterValues { it == null }.keys.map {
                Issue(id, null, "The report does not give the status of $it from ${previous?.id}.", kind = NO_STATUS)
            }
        return old.map { it.copy(state = states[it.id] ?: it.state) } + created to missing
    }

    private companion object {
        // External: https://docs.kernel.org/process/submitting-patches.html a commit ID shortened to its
        // first 12 characters
        const val SHORT = 12
        const val REGULAR_FILE = "100644"
        const val TYPE = "--type"
        const val PREVIOUS =
            "--previous <record> names the record before a follow-up or a full review. A follow-up needs one, and a " +
                "short review takes none."
        const val UNKNOWN_TYPE = "unknown-review-type"
        const val WITHOUT_PREVIOUS = "follow-up-without-previous-record"
        const val SHORT_WITH_PREVIOUS = "short-review-with-previous-record"
        const val UNREADABLE_REPORT = "unreadable-report"
        const val UNKNOWN_COMMIT = "unknown-commit"
        const val UNUSABLE_PREVIOUS = "unusable-previous-record"
        const val OTHER_TREE = "previous-record-of-another-tree"
        const val SHORT_OVER_LIMIT = "short-review-over-line-limit"
        const val FOLLOW_UP_OVER_LIMIT = "follow-up-over-line-limit"
        const val NO_STATUS = "issue-without-status"
    }
}
