package de.seuhd.codeslop.cli.mutation

/**
 * The numbers of a mutation report that the review skills use. The mutation score counts the killed of all valid
 * mutants, and the test strength the killed of the covered ones. The tests that kill no mutant and the surviving
 * mutants follow.
 */
data class Summary(
    val total: Int,
    val killed: Int,
    val survived: Int,
    val noCoverage: Int,
    val score: Double,
    val strength: Double,
    /** The tests that kill no mutant, or null when the report cannot tell, for the reason in [unknownKillingTests]. */
    val testsWithoutKill: List<String>?,
    val survivors: List<Mutant>,
    val unknownKillingTests: String? = null
) {
    fun format(): String =
        buildString {
            appendLine("Mutants: $total, killed $killed, survived $survived, without coverage $noCoverage")
            appendLine("Mutation score: ${percent(score)}, test strength: ${percent(strength)}")
            if (testsWithoutKill == null) {
                appendLine("Tests that kill no mutant: unknown, because $unknownKillingTests")
            } else {
                appendLine("Tests that kill no mutant (${testsWithoutKill.size}):")
                testsWithoutKill.forEach { appendLine("  $it") }
            }
            appendLine("Surviving mutants (${survivors.size}):")
            survivors.forEach { appendLine("  ${it.file}:${it.line}: ${it.mutator}") }
        }

    private fun percent(value: Double) = "%.1f%%".format(value * PERCENT)

    companion object {
        private const val PERCENT = 100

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
