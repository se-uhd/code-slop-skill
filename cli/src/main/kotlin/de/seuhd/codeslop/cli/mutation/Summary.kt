package de.seuhd.codeslop.cli.mutation

/**
 * The numbers of a mutation report that the review skills use: the mutation score (killed of all valid mutants), the
 * test strength (killed of the covered valid mutants), the tests that kill no mutant, and the surviving mutants.
 */
data class Summary(
    val total: Int,
    val killed: Int,
    val survived: Int,
    val noCoverage: Int,
    val score: Double,
    val strength: Double,
    val testsWithoutKill: List<String>,
    val survivors: List<Mutant>
) {
    fun format(): String =
        buildString {
            appendLine("Mutants: $total, killed $killed, survived $survived, without coverage $noCoverage")
            appendLine("Mutation score: ${percent(score)}, test strength: ${percent(strength)}")
            appendLine("Tests that kill no mutant (${testsWithoutKill.size}):")
            testsWithoutKill.forEach { appendLine("  $it") }
            appendLine("Surviving mutants (${survivors.size}):")
            survivors.forEach { appendLine("  ${it.file}:${it.line}: ${it.mutator}") }
        }

    private fun percent(value: Double) = "%.1f%%".format(value * PERCENT)

    companion object {
        private const val PERCENT = 100

        fun of(report: MutationReport): Summary {
            val valid = report.mutants.filter { it.status != MutantStatus.INVALID }
            val killed = valid.count { it.status == MutantStatus.KILLED || it.status == MutantStatus.TIMED_OUT }
            val noCoverage = valid.count { it.status == MutantStatus.NO_COVERAGE }
            val covered = valid.size - noCoverage
            val killers = report.mutants.flatMap { it.killingTests }.toSet()
            return Summary(
                total = valid.size,
                killed = killed,
                survived = valid.count { it.status == MutantStatus.SURVIVED },
                noCoverage = noCoverage,
                score = if (valid.isEmpty()) 0.0 else killed.toDouble() / valid.size,
                strength = if (covered == 0) 0.0 else killed.toDouble() / covered,
                testsWithoutKill =
                    report.tests
                        .filter { it !in killers }
                        .distinct()
                        .sorted(),
                survivors =
                    valid.filter { it.status == MutantStatus.SURVIVED }.sortedWith(
                        compareBy({ it.file }, { it.line })
                    )
            )
        }
    }
}
