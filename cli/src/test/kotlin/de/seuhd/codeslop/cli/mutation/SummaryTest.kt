package de.seuhd.codeslop.cli.mutation

import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SummaryTest {
    private fun mutant(
        status: MutantStatus,
        file: String = "a.kt",
        line: Int = 1,
        killingTests: List<String> = emptyList()
    ) = Mutant(file, line, "Math", status, killingTests = killingTests)

    private fun summary(
        vararg mutants: Mutant,
        tests: List<String> = emptyList()
    ) = Summary.of(MutationReport("pitest", mutants.toList(), tests))

    @Test
    fun `counts a timed out mutant as killed and leaves out an invalid one`() {
        val summary =
            summary(
                mutant(MutantStatus.KILLED),
                mutant(MutantStatus.TIMED_OUT),
                mutant(MutantStatus.SURVIVED),
                mutant(MutantStatus.NO_COVERAGE),
                mutant(MutantStatus.INVALID)
            )

        assertThat(listOf(summary.total, summary.killed, summary.survived, summary.noCoverage))
            .containsExactly(4, 2, 1, 1)
        assertThat(summary.score).isEqualTo(0.5)
        assertThat(summary.strength).isEqualTo(2.0 / 3)
    }

    @Test
    fun `scores a report without valid mutants with zero`() {
        val empty = summary()
        val invalid = summary(mutant(MutantStatus.INVALID))

        assertThat(listOf(empty.score, empty.strength, invalid.score, invalid.strength)).containsOnly(0.0)
    }

    @Test
    fun `gives a strength of zero when no test covers a mutant`() {
        val summary = summary(mutant(MutantStatus.NO_COVERAGE), mutant(MutantStatus.NO_COVERAGE))

        assertThat(summary.strength).isZero()
        assertThat(summary.noCoverage).isEqualTo(2)
    }

    @Test
    fun `lists each test that does not kill a mutant once and in order`() {
        val summary =
            summary(
                mutant(MutantStatus.KILLED, killingTests = listOf("b")),
                tests = listOf("d", "b", "c", "d")
            )

        assertThat(summary.testsWithoutKill).containsExactly("c", "d")
    }

    @Test
    fun `sorts the survivors by file and then by line`() {
        val summary =
            summary(
                mutant(MutantStatus.SURVIVED, file = "b.kt", line = 1),
                mutant(MutantStatus.SURVIVED, file = "a.kt", line = 9),
                mutant(MutantStatus.KILLED, file = "a.kt", line = 5),
                mutant(MutantStatus.SURVIVED, file = "a.kt", line = 3)
            )

        assertThat(summary.survivors.map { it.file to it.line })
            .containsExactly("a.kt" to 3, "a.kt" to 9, "b.kt" to 1)
    }

    @Test
    fun `prints the percentages, the tests without a kill, and the place of each survivor`() {
        val text =
            summary(
                mutant(MutantStatus.KILLED, killingTests = listOf("kills")),
                mutant(MutantStatus.SURVIVED, file = "lib/a.kt", line = 7),
                tests = listOf("idle")
            ).format()

        assertThat(text).containsPattern("""50[.,]0%""")
        assertThat(OutputRows.placesAndKinds(text)).containsExactly(
            null to "mutant-count",
            null to "mutation-score",
            null to "test-that-passes-with-every-mutant",
            "lib/a.kt:7" to "surviving-mutant"
        )
        assertThat(text.lines().filter { it.isNotBlank() }).allMatch { it.startsWith("[") || ": [" in it }
        assertThat(text.lines()).contains("[test-that-passes-with-every-mutant] idle")
        assertThat(text).doesNotContain("kills")
    }
}
