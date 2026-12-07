package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation

/**
 * The output of `check-review` for the pushed commits of [ref] (ADR 016). It names each run of uncovered commits with
 * the command of a short or a full review, by its changed lines. An open finding of an uncovered commit gets the
 * command of the verification pass, which alone closes it, and a finding that a later record closed the commit of the
 * fix. Its notes name the records that cover the push with their cost, and the new base of a rebase.
 */
class PushReport(
    private val trees: Trees,
    private val ref: String,
    private val review: ReviewConfig,
    private val chained: (String) -> Int = { 0 }
) {
    fun report(
        pushed: List<String>,
        result: Coverage.Result
    ): CheckResult {
        val uncovered =
            runs(
                pushed,
                buildSet {
                    addAll(result.uncovered)
                    removeAll(result.fixed.keys)
                    removeAll(result.blocked)
                }
            ).map(::uncovered)
        val fixed = result.fixed.map { (commit, blocks) -> fixed(commit, blocks) }
        val findings =
            result.findings.flatMap { (id, findings) ->
                findings.map {
                    val place = "${it.severity}, ${it.places.joinToString()}, ${it.title}"
                    val finding = "${it.id} of the review record ${it.record.take(SHORT)} is ${it.state}: $place"
                    Violation(
                        ref,
                        null,
                        "$finding. Close it with a verification pass: adversarial-review-diff --previous $id"
                    )
                }
            }
        val records =
            result.used.map { record ->
                val witness = if (record.witnessed) "" else ", unwitnessed"
                "$ref: the review record ${record.id.take(
                    SHORT
                )} (${record.kind}$witness, ${record.cost}) covers the push."
            }
        val rebased =
            result.rebased.distinct().map {
                "$ref: the change was rebased onto ${it.take(SHORT)}, which no review saw together with the change."
            }
        return CheckResult(
            violations =
                buildList {
                    addAll(uncovered)
                    addAll(findings)
                    addAll(fixed)
                },
            notes =
                records + rebased
        )
    }

    private fun uncovered(run: List<String>): Violation {
        val from = trees.parents(run.first()).firstOrNull()
        val start = from?.let(trees::tree) ?: trees.emptyTree
        val lines =
            trees.diffs
                .changedLines(start, checkNotNull(trees.tree(run.last())))
                .values
                .sum()
        val kind = if (lines + chained(start) < review.shortLines) "a short review" else "a full review"
        val subjects = trees.subjects(run)
        val commits = run.joinToString { "${it.take(SHORT)} (${subjects.getValue(it)})" }
        val command = "adversarial-review-diff ${from ?: ReviewRange.EMPTY}..${run.last()}"
        return Violation(
            ref,
            null,
            "no review record covers the trees of $commits. Run $kind of $lines changed lines: $command"
        )
    }

    private fun fixed(
        commit: String,
        blocks: List<RecordChain.Block>
    ): Violation {
        val closed =
            blocks.joinToString { block ->
                val record = checkNotNull(block.closed)
                "${block.finding.id} of the review record ${block.finding.record.take(SHORT)}, which " +
                    "${record.id.take(SHORT)} closed at ${record.head.commit?.take(SHORT)}"
            }
        val subject = "${commit.take(SHORT)} (${trees.subjects(listOf(commit)).getValue(commit)})"
        return Violation(ref, null, "$subject has the defect of $closed. Push the commit of the fix with it.")
    }

    private fun runs(
        pushed: List<String>,
        uncovered: Set<String>
    ): List<List<String>> =
        pushed
            .fold(mutableListOf<MutableList<String>>()) { runs, commit ->
                when {
                    commit !in uncovered -> runs.add(mutableListOf())
                    runs.isEmpty() -> runs.add(mutableListOf(commit))
                    else -> runs.last().add(commit)
                }
                runs
            }.filter { it.isNotEmpty() }

    private companion object {
        const val SHORT = 12
    }
}
