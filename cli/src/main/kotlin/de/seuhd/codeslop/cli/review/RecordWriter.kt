package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles
import java.nio.file.Files
import java.time.Clock
import java.time.Instant

/**
 * Writes the record of one review: the nodes of its [ReviewRange], the findings of the report with the node from which
 * their lines exist, and the witness of [WitnessCheck], within the [FixLimits] of its kind. The changed lines and the
 * areas of a review leave out its exempt changes, and they count the untracked files of a review of the working tree.
 */
class RecordWriter(
    private val trees: Trees,
    private val store: RecordStore,
    private val config: Config,
    private val env: Map<String, String>,
    private val clock: Clock
) {
    private val limits = ReviewConfig(config)
    private val exempt = ExemptChanges(trees, listOf(config))

    /** The changed lines of a review and the areas that its changed files need. */
    data class Scope(
        val lines: Int,
        val areas: List<String>
    )

    /** The scope of a review from the tree [base] to the commit or tree [target], without its exempt changes. */
    fun scope(
        base: String,
        target: String
    ): Scope {
        val changed = exempt.reviewed(base, target)
        return Scope(changed.values.sum(), ReviewAreas(TestFiles(trees.root, config)).of(changed.keys))
    }

    /** A review to record: the report, the range from the base to the head, the kind, the previous record, the run. */
    data class Review(
        val report: String,
        val base: String,
        val head: String,
        val kind: String,
        val previous: String?,
        val run: String
    )

    private class Refused(
        val reason: String
    ) : RuntimeException(reason)

    fun write(review: Review): Recorder.Outcome =
        try {
            written(review)
        } catch (e: Refused) {
            Recorder.Outcome(null, CheckResult(failures = listOf(e.reason)))
        }

    private fun written(review: Review): Recorder.Outcome {
        if (review.kind !in ReviewRecord.KINDS) fail("--kind is one of ${ReviewRecord.KINDS.joinToString()}.")
        if ((review.kind == ReviewRecord.VERIFY) != (review.previous != null)) fail(PREVIOUS)
        val text =
            runCatching { Files.readString(trees.root.resolve(review.report)) }.getOrNull()
                ?: fail("${review.report} cannot be read.")
        val report = ReportFindings.ofReport(text)
        val range = ReviewRange(trees, review.base, review.head)
        val base = range.base ?: fail("--base ${review.base} is no commit of ${trees.root}.")
        val head = range.head ?: fail("--head ${review.head} is no commit of ${trees.root}.")
        val previous =
            review.previous?.let {
                (store.read(it) as? RecordStore.Valid)?.record
                    ?: fail("The record $it cannot be used.")
            }
        val target = checkNotNull(range.target)
        val scope = scope(base.tree, target)
        val lines = scope.lines
        val run = range.run(review.run)
        val witness = WitnessCheck(store, limits, env).check(review.kind, run, report.findings, previous, scope.areas)
        val id = store.newId(base.tree, head.tree)
        val nodes = range.nodes()
        val (findings, missing) = findings(id, report.findings, previous, nodes, range, witness.states)
        val violations =
            report.problems.map { Violation(review.report, null, "$it.") } +
                limits(review, previous, base, target, lines) + witness.violations + missing
        return if (violations.isNotEmpty()) {
            Recorder.Outcome(null, CheckResult(violations = violations))
        } else {
            val record =
                ReviewRecord(
                    id = id,
                    kind = review.kind,
                    previous = previous?.id,
                    run = review.run,
                    time = Instant.now(clock).toString(),
                    nodes = nodes,
                    worktree = range.worktree,
                    untracked = range.untracked,
                    findings = findings,
                    witnessed = witness.subagents.isNotEmpty(),
                    client = witness.client,
                    session = witness.session,
                    subagents = witness.subagents,
                    cost = witness.cost,
                    lines = lines,
                    report = Witness.sha256(text)
                )
            store.write(record, text, checkNotNull(head.commit))
            Recorder.Outcome(id, CheckResult(notes = listOfNotNull(UNWITNESSED.takeIf { !record.witnessed })))
        }
    }

    private fun limits(
        review: Review,
        previous: ReviewRecord?,
        base: Node,
        target: String,
        lines: Int
    ): List<Violation> {
        val fixes = FixLimits(trees, store, limits, exempt::reviewed)
        val chain = "ends at the tree ${previous?.head?.tree?.take(SHORT)}, not at the base of this pass."
        val passed = previous?.let { record -> store.all().first.firstOrNull { it.previous == record.id } }
        val next =
            passed?.let {
                "has the verification pass ${it.id} already, so the next pass starts from that record: " +
                    "--previous ${it.id}."
            }
        val unreadable = previous?.let { store.unreadable() }.orEmpty()
        val unknown =
            "can have a verification pass among the review records ${unreadable.joinToString()}, which changed or " +
                "lost their folder, so no further pass of it is recorded. Restore them, or ask the maintainer to " +
                "remove each of them with its folder and its ref."
        return listOfNotNull(
            previous?.takeIf { it.head.tree != base.tree }?.let { Violation(it.id, null, chain) },
            next?.let { Violation(checkNotNull(previous).id, null, it) },
            unknown.takeIf { unreadable.isNotEmpty() }?.let { Violation(checkNotNull(previous).id, null, it) }
        ) +
            (if (review.kind == ReviewRecord.SHORT) fixes.short(base.tree, lines) else emptyList()) +
            previous?.let { fixes.verify(it, target) }.orEmpty()
    }

    private fun fail(reason: String): Nothing = throw Refused(reason)

    private fun findings(
        id: String,
        report: List<Finding>,
        previous: ReviewRecord?,
        nodes: List<Node>,
        range: ReviewRange,
        verified: Map<String, String>?
    ): Pair<List<RecordFinding>, List<Violation>> {
        val old = previous?.findings.orEmpty()
        val created =
            report.filter { finding -> old.none { it.id == finding.id } }.map {
                RecordFinding(it.id, it.title, it.severity, it.places, ReportFindings.OPEN, node(it, nodes, range), id)
            }
        val states = old.associate { finding -> finding.id to report.firstOrNull { it.id == finding.id }?.state }
        val missing =
            states
                .filterValues {
                    it == null
                }.keys
                .map { Violation(id, null, "The report gives no state of $it of ${previous?.id}.") }
        return old.map { carry(it, verified?.get(it.id) ?: states[it.id]) } + created to missing
    }

    private fun carry(
        old: RecordFinding,
        state: String?
    ): RecordFinding =
        when {
            state == null || state == old.state -> old
            state == ReportFindings.ACCEPTED -> old.copy(state = ReportFindings.OPEN, acceptable = true)
            else -> old.copy(state = state, acceptable = false, maintainer = false)
        }

    private fun node(
        finding: Finding,
        nodes: List<Node>,
        range: ReviewRange
    ): Int =
        finding.places.minOfOrNull { place ->
            val commit = if (range.worktree) null else range.last
            val blamed = place.start?.let { trees.diffs.blame(commit, place.path, it, place.end ?: it) }
            blamed.orEmpty().minOfOrNull { blamedCommit ->
                if (blamedCommit.all {
                        it == '0'
                    }
                ) {
                    nodes.lastIndex
                } else {
                    nodes.indexOfFirst { it.commit == blamedCommit }.coerceAtLeast(0)
                }
            } ?: 0
        } ?: 0

    private companion object {
        const val SHORT = 12
        const val PREVIOUS =
            "--previous <record> names the record before a verification pass, and only --kind verify has one."
        const val UNWITNESSED = "The record is unwitnessed, so the check names it at each push."
    }
}
