package de.seuhd.codeslop.cli.mutation

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

class MutationAdapterTest {
    private fun summary(
        tool: String,
        report: String
    ): Summary {
        val path = Path.of(MutationAdapterTest::class.java.getResource("/mutation/$tool/$report")!!.toURI())
        return Summary.of(MutationAdapters.byTool(tool)!!.parse(path))
    }

    @Test
    fun `reads the killing and succeeding tests of PIT`() {
        val summary = summary("pit", "mutations.xml")

        assertThat(
            listOf(summary.total, summary.killed, summary.survived, summary.noCoverage)
        ).containsExactly(3, 1, 1, 1)
        assertThat(summary.strength).isEqualTo(0.5)
        assertThat(summary.testsWithoutKill).containsExactly("a.b.PriceTest.[method:prints()]")
        assertThat(summary.survivors.map { it.file to it.line }).containsExactly("a/b/Price.kt" to 14)
    }

    @Test
    fun `reads the test names of the report schema of Stryker and leaves out invalid mutants`() {
        val summary = summary("stryker", "mutation.json")

        assertThat(listOf(summary.total, summary.killed, summary.survived)).containsExactly(2, 1, 1)
        assertThat(summary.testsWithoutKill).containsExactly("src/price.test.ts: prints the total")
    }

    @Test
    fun `reads the report of gremlins with its comments and without tests`() {
        val summary = summary("gremlins", "gremlins.json")

        assertThat(listOf(summary.total, summary.killed, summary.survived)).containsExactly(2, 1, 1)
        assertThat(summary.testsWithoutKill).isEmpty()
    }

    @Test
    fun `reads the results and the list of tests of the shell sampler`() {
        val summary = summary("shell-sampler", "results.tsv")

        assertThat(summary.score).isEqualTo(0.5)
        assertThat(summary.testsWithoutKill).containsExactly("the c test")
    }

    @Test
    fun `registers an adapter for each directory of mutation`() {
        assertThat(
            MutationAdapters.all.map {
                it.tool
            }
        ).containsExactlyInAnyOrder("pit", "stryker", "gremlins", "shell-sampler")
    }
}
