package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.TestFiles
import java.nio.file.Files
import java.time.Clock
import java.time.Instant

/**
 * Writes the record of one review: the nodes of its [ReviewRange], the findings of the report, each with the node from
 * which its lines exist, and the witness from [WitnessCheck]. It refuses a review beyond the [FixLimits] of its kind.
 * The changed lines and the areas leave out exempt changes, and for a review of the working tree, they include the
 * untracked files.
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

    /** The number of changed lines in a review, and the review areas that its changed files need. */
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
        val base = range.base ?: fail("--base ${review.base} is not a commit in ${trees.root}.")
        val head = range.head ?: fail("--head ${review.head} is not a commit in ${trees.root}.")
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
        val (findings, missing) = findings(id, report.findings, previous, nodes, range)
        val violations =
            buildList {
                addAll(report.problems.map { Violation(review.report, null, "$it.") })
                addAll(limits(review, previous, base, target, lines))
                addAll(witness.violations)
                addAll(missing)
            }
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
        return when {
            previous != null -> chain(previous, base) + fixes.verify(previous, target)
            review.kind == ReviewRecord.SHORT -> fixes.short(base.tree, lines)
            else -> emptyList()
        }
    }

    private fun chain(
        previous: ReviewRecord,
        base: Node
    ): List<Violation> {
        val passed = store.all().first.firstOrNull { it.previous == previous.id }
        val unreadable = store.unreadable()
        val unknown =
            "may already have a verification pass among the review records ${unreadable.joinToString()}, which " +
                "changed or lost their folder, so review-record refuses another pass of it. Restore those records, " +
                "or ask the maintainer to remove each one together with its folder and its ref."
        return listOfNotNull(
            "ends at the tree ${previous.head.tree.take(SHORT)}, not at the base of this pass."
                .takeIf { previous.head.tree != base.tree },
            passed?.let {
                "already has the verification pass ${it.id}, so the next pass must start from that record: " +
                    "--previous ${it.id}."
            },
            unknown.takeIf { unreadable.isNotEmpty() }
        ).map { Violation(previous.id, null, it) }
    }

    private fun fail(reason: String): Nothing = throw Refused(reason)

    private fun findings(
        id: String,
        report: List<Finding>,
        previous: ReviewRecord?,
        nodes: List<Node>,
        range: ReviewRange
    ): Pair<List<RecordFinding>, List<Violation>> {
        val old = previous?.findings.orEmpty()
        val known = old.map { it.id }.toSet()
        val created =
            report.filter { it.id !in known }.map {
                RecordFinding(it.id, it.title, it.severity, it.places, ReportFindings.OPEN, node(it, nodes, range), id)
            }
        val states = old.associate { finding -> finding.id to report.firstOrNull { it.id == finding.id }?.state }
        val missing =
            states
                .filterValues {
                    it == null
                }.keys
                .map { Violation(id, null, "The report does not give the state of $it from ${previous?.id}.") }
        return old.map { carry(it, states[it.id]) } + created to missing
    }

    private fun carry(
        old: RecordFinding,
        state: String?
    ): RecordFinding =
        when (state) {
            null, old.state -> old
            ReportFindings.ACCEPTED -> old.copy(state = ReportFindings.OPEN, acceptable = true)
            else -> old.copy(state = state, acceptable = false, maintainer = false)
        }

    private fun node(
        finding: Finding,
        nodes: List<Node>,
        range: ReviewRange
    ): Int {
        val commit = if (range.worktree) null else range.last
        val commits = nodes.map { it.commit }
        val last = nodes.lastIndex
        val indexes =
            finding.places.map { place ->
                val blamed = place.start?.let { trees.diffs.blame(commit, place.path, it, place.end ?: it) }.orEmpty()
                val found = blamed.map { if (UNCOMMITTED.matches(it)) last else commits.indexOf(it).coerceAtLeast(0) }
                found.minOrNull() ?: 0
            }
        return indexes.minOrNull() ?: 0
    }

    private companion object {
        const val SHORT = 12
        const val PREVIOUS =
            "--previous <record> names the record before a verification pass, and only --kind verify has one."
        const val UNWITNESSED = "The record is unwitnessed, and check-review marks it so at every push that it covers."
        private val UNCOMMITTED = Regex("0+")
    }
}
