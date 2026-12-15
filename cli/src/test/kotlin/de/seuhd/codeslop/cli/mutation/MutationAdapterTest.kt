package de.seuhd.codeslop.cli.mutation

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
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
    fun `reports that a report of PIT without the full mutation matrix cannot show which tests do not kill a mutant`() {
        val summary = summary("pit", "mutations-without-matrix.xml")

        assertThat(summary.killed).isEqualTo(1)
        assertThat(summary.testsWithoutKill).isNull()
        assertThat(summary.format()).contains("unknown")
    }

    @Test
    fun `reads the test names of the report schema of Stryker and leaves out invalid mutants`() {
        val summary = summary("stryker", "mutation.json")

        assertThat(listOf(summary.total, summary.killed, summary.survived)).containsExactly(2, 1, 1)
        assertThat(summary.testsWithoutKill).containsExactly("src/price.test.ts: prints the total")
    }

    @Test
    fun `reports that a report of Stryker without killedBy cannot show which tests do not kill a mutant`() {
        val summary = summary("stryker", "mutation-without-killing-tests.json")

        assertThat(summary.score).isEqualTo(1.0)
        assertThat(summary.testsWithoutKill).isNull()
    }

    @Test
    fun `reads the report of gremlins with its comments and reports that it does not name tests`() {
        val summary = summary("gremlins", "gremlins.json")

        assertThat(listOf(summary.total, summary.killed, summary.survived)).containsExactly(2, 1, 1)
        assertThat(summary.testsWithoutKill).isNull()
    }

    @Test
    fun `reads the results and the list of tests of the shell sampler`() {
        val summary = summary("shell-sampler", "results.tsv")

        assertThat(summary.score).isEqualTo(0.5)
        assertThat(summary.testsWithoutKill).containsExactly("tests/a.bats: the c test")
    }

    @Test
    fun `keeps two tests of the shell sampler with the same name in two files apart`() {
        val summary = summary("shell-sampler", "same-name/results.tsv")

        assertThat(summary.testsWithoutKill).containsExactly("tests/b.bats: works")
    }

    @ParameterizedTest
    @CsvSource("pit, mutations.xml", "stryker, mutation.json", "gremlins, gremlins.json", "shell-sampler, results.tsv")
    fun `names the tool in the report that it parses`(
        tool: String,
        report: String
    ) {
        val path = Path.of(MutationAdapterTest::class.java.getResource("/mutation/$tool/$report")!!.toURI())

        assertThat(MutationAdapters.byTool(tool)!!.parse(path).tool).isEqualTo(tool)
    }

    @Test
    fun `registers an adapter for each directory of mutation`() {
        val directories =
            Files.list(ROOT.resolve("plugins/code-slop/mutation")).use { dirs ->
                dirs.filter { Files.isDirectory(it) }.map { it.fileName.toString() }.toList()
            }

        assertThat(MutationAdapters.all.map { it.tool }).isNotEmpty().containsExactlyInAnyOrderElementsOf(directories)
    }

    private companion object {
        val ROOT: Path = Path.of(System.getProperty("user.dir")).parent
    }
}
