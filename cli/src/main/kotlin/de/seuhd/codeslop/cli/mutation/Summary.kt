package de.seuhd.codeslop.cli.mutation

import de.seuhd.codeslop.cli.check.row

/**
 * The figures from a mutation report that the review skills use. The mutation score is the share of valid mutants that
 * the tests killed, and the test strength is the share of covered mutants that they killed. [format] prints them as
 * rows, then a row for each test that passes with every mutant and for each surviving mutant.
 */
data class Summary(
    val total: Int,
    val killed: Int,
    val survived: Int,
    val noCoverage: Int,
    val score: Double,
    val strength: Double,
    /**
     * The tests that do not kill a mutant, or null when the report does not show them, for the reason in
     * [unknownKillingTests].
     */
    val testsWithoutKill: List<String>?,
    val survivors: List<Mutant>,
    val unknownKillingTests: String? = null
) {
    fun format(): String =
        buildString {
            appendLine(row(COUNT, "Mutants: $total, killed $killed, survived $survived, without coverage $noCoverage"))
            appendLine(row(SCORE, "Mutation score: ${percent(score)}, test strength: ${percent(strength)}"))
            if (testsWithoutKill == null) {
                appendLine(row(UNKNOWN, "$PASSING: unknown, because $unknownKillingTests"))
            } else {
                testsWithoutKill.forEach { appendLine(row(PASSING_TEST, it)) }
            }
            survivors.forEach { appendLine(row(SURVIVOR, it.mutator, it.file, it.line)) }
        }

    private fun percent(value: Double) = "%.1f%%".format(value * PERCENT)

    companion object {
        private const val PERCENT = 100

        private const val PASSING = "Tests that pass with every mutant"
        private const val COUNT = "mutant-count"
        private const val SCORE = "mutation-score"
        private const val UNKNOWN = "unknown-mutant-killing-tests"
        private const val PASSING_TEST = "test-that-passes-with-every-mutant"
        private const val SURVIVOR = "surviving-mutant"

        fun of(report: MutationReport): Summary {
            val valid = report.mutants.filter { it.status != MutantStatus.INVALID }
            val counts = valid.groupingBy { it.status }.eachCount()
            val killed = counts.getOrDefault(MutantStatus.KILLED, 0) + counts.getOrDefault(MutantStatus.TIMED_OUT, 0)
            val noCoverage = counts.getOrDefault(MutantStatus.NO_COVERAGE, 0)
            val covered = valid.size - noCoverage
            val killingTests = report.mutants.flatMap { it.killingTests }.toSet()
            return Summary(
                total = valid.size,
                killed = killed,
                survived = counts.getOrDefault(MutantStatus.SURVIVED, 0),
                noCoverage = noCoverage,
                score = if (valid.isEmpty()) 0.0 else killed.toDouble() / valid.size,
                strength = if (covered == 0) 0.0 else killed.toDouble() / covered,
                testsWithoutKill =
                    report.tests
                        .filter { it !in killingTests }
                        .distinct()
                        .sorted()
                        .takeIf { report.unknownKillingTests == null },
                survivors =
                    valid.filter { it.status == MutantStatus.SURVIVED }.sortedWith(
                        compareBy({ it.file }, { it.line })
                    ),
                unknownKillingTests = report.unknownKillingTests
            )
        }
    }
}
