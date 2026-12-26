package de.seuhd.codeslop.cli.mutation.stryker

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

class StrykerAdapterTest {
    @TempDir
    lateinit var work: Path

    private fun parse(json: String): MutationReport {
        val report = work.resolve("mutation.json")
        Files.writeString(report, json)
        return StrykerAdapter().parse(report)
    }

    private fun file(vararg mutants: String) = """{"files":{"a.ts":{"mutants":[${mutants.joinToString(",")}]}}}"""

    @ParameterizedTest
    @CsvSource(
        "Killed, KILLED",
        "Survived, SURVIVED",
        "NoCoverage, NO_COVERAGE",
        "Timeout, TIMED_OUT",
        "RuntimeError, INVALID"
    )
    fun `maps each status of the report schema`(
        status: String,
        expected: MutantStatus
    ) {
        assertThat(parse(file("""{"status":"$status"}""")).mutants.single().status).isEqualTo(expected)
    }

    @Test
    fun `reads the line where a mutant starts`() {
        val mutant = parse(file("""{"status":"Killed","location":{"start":{"line":7},"end":{"line":9}}}""")).mutants

        assertThat(mutant.single().line).isEqualTo(7)
    }

    @Test
    fun `reads a mutant without location and mutator as line 0 of its file`() {
        val mutant = parse(file("""{"status":"Survived"}""")).mutants.single()

        assertThat(mutant).isEqualTo(Mutant("a.ts", 0, "", MutantStatus.SURVIVED))
    }

    @Test
    fun `keeps the ID of a test that the report does not name`() {
        val report =
            parse(
                """{"files":{"a.ts":{"mutants":[{"status":"Killed","killedBy":["t1","t9"],""" +
                    """"coveredBy":["t9","t2"]}]}},"testFiles":{"a.test.ts":{"tests":[{"id":"t1","name":"adds"}]}}}"""
            )

        assertThat(report.mutants.single().killingTests).containsExactly("a.test.ts: adds", "t9")
        assertThat(report.mutants.single().coveringTests).containsExactly("a.test.ts: adds", "t9", "t2")
        assertThat(report.tests).containsExactly("a.test.ts: adds")
    }

    @Test
    fun `takes the covering tests as the tests of a report without test files`() {
        val report =
            parse(
                file(
                    """{"status":"Killed","killedBy":["x"],"coveredBy":["y"]}""",
                    """{"status":"Survived","coveredBy":["y","z"]}"""
                )
            )

        assertThat(report.tests).containsExactly("x", "y", "z")
    }

    @Test
    fun `the summary of a report without test files does not list the tests that pass with every mutant`() {
        val report = parse(file("""{"status":"Killed","killedBy":["x"],"coveredBy":["x","y"]}"""))

        assertThat(OutputRows.kinds(Summary.of(report).format()))
            .containsExactly("mutant-count", "mutation-score", "unknown-mutant-killing-tests")
    }

    @Test
    fun `skips the entries that are no mutant and reads nothing from a report that is no object`() {
        assertThat(parse("""{"files":{"a.ts":{"mutants":[1,"x"]},"b.ts":2}}""").mutants).isEmpty()
        assertThat(parse("[]").mutants).isEmpty()
    }
}
