package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation

/**
 * The output of `check-review` for the pushed commits of [ref] (ADR 016). It names each run of uncovered commits with
 * the command of a short or a full review, by its changed lines, and each open finding with the command of the
 * verification pass. Its notes name the records that cover the push with their cost, and the new base of a rebase.
 */
class PushReport(
    private val trees: Trees,
    private val ref: String,
    private val review: ReviewConfig
) {
    fun report(
        pushed: List<String>,
        result: Coverage.Result
    ): CheckResult {
        val uncovered = runs(pushed, result.uncovered.toSet()).map(::uncovered)
        val findings =
            result.findings.flatMap { (id, findings) ->
                findings.map {
                    val finding = "${it.id} of the review record ${id.take(
                        SHORT
                    )} is ${it.state}: ${it.severity}, ${it.places.joinToString()}, ${it.title}"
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
            violations = if (uncovered.isEmpty()) emptyList() else uncovered + findings,
            notes =
                records + rebased
        )
    }

    private fun uncovered(run: List<String>): Violation {
        val from = trees.parents(run.first()).firstOrNull()
        val lines =
            trees.diffs
                .changedLines(
                    from?.let(trees::tree) ?: trees.emptyTree,
                    checkNotNull(trees.tree(run.last()))
                ).values
                .sum()
        val kind = if (lines < review.shortLines) "a short review" else "a full review"
        val commits = run.joinToString { "${it.take(SHORT)} (${trees.subject(it)})" }
        val command = "adversarial-review-diff ${from ?: ReviewRange.EMPTY}..${run.last()}"
        return Violation(
            ref,
            null,
            "no review record covers the trees of $commits. Run $kind of $lines changed lines: $command"
        )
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
