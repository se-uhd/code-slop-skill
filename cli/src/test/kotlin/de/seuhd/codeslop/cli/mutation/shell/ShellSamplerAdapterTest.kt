package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ShellSamplerAdapterTest {
    @TempDir
    lateinit var work: Path

    private fun parse(vararg rows: String): MutationReport {
        val report = work.resolve("results.tsv")
        Files.writeString(report, rows.joinToString("\n"))
        return ShellSamplerAdapter().parse(report)
    }

    @Test
    fun `reads a row of four fields without tests and skips shorter and blank rows`() {
        val report = parse("lib/a.sh\t3\tnz\tsurvived", "", "lib/a.sh\t4\tnz", "   ")

        assertThat(report.mutants).containsExactly(Mutant("lib/a.sh", 3, "nz", MutantStatus.SURVIVED))
    }

    @Test
    fun `reads line 0 for a line that is no number and an unknown status as invalid`() {
        val mutant = parse("lib/a.sh\tx\tnz\terror\t[[ -z \$x ]]\t").mutants.single()

        assertThat(mutant.line).isZero()
        assertThat(mutant.status).isEqualTo(MutantStatus.INVALID)
        assertThat(mutant.killingTests).isEmpty()
    }

    @Test
    fun `takes the killing tests as the tests when the list of tests is missing`() {
        val report =
            parse(
                "lib/a.sh\t3\tnz\tkilled\tx\tthe a test|the b test",
                "lib/a.sh\t5\tnz\tkilled\tx\tthe b test| |the c test"
            )

        assertThat(report.mutants.last().killingTests).containsExactly("the b test", "the c test")
        assertThat(report.tests).containsExactly("the a test", "the b test", "the c test")
    }

    @Test
    fun `takes the killing tests from the last field of a row that a tab of the mutated line widened`() {
        val mutant = parse("lib/a.sh\t3\tret\tkilled\t\t\treturn 0\ttests/lib.bats: check fails").mutants.single()

        assertThat(mutant.killingTests).containsExactly("tests/lib.bats: check fails")
    }

    @Test
    fun `reads the names of the tests from the list next to the results`() {
        Files.writeString(work.resolve("tests.tsv"), "t/a.bats\tthe a test\n\nt/a.bats\tthe d test\n")

        val report = parse("lib/a.sh\t3\tnz\tkilled\tx\tthe a test")

        assertThat(report.tests).containsExactly("t/a.bats: the a test", "t/a.bats: the d test")
    }
}
