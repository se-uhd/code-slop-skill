package de.seuhd.codeslop.cli.mutation.gremlins

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

class GremlinsAdapterTest {
    @TempDir
    lateinit var work: Path

    private fun parse(json: String): List<Mutant> {
        val report = work.resolve("gremlins.json")
        Files.writeString(report, json)
        return GremlinsAdapter().parse(report).mutants
    }

    @ParameterizedTest
    @CsvSource(
        "KILLED, KILLED",
        "LIVED, SURVIVED",
        "NOT COVERED, NO_COVERAGE",
        "TIMED OUT, TIMED_OUT",
        "NOT VIABLE, INVALID"
    )
    fun `maps each status of gremlins`(
        status: String,
        expected: MutantStatus
    ) {
        val mutants = parse("""{"files":[{"file_name":"a.go","mutations":[{"line":3,"status":"$status"}]}]}""")

        assertThat(mutants.single().status).isEqualTo(expected)
    }

    @Test
    fun `reads a mutation without line, type, and file name as line 0 of an unnamed file`() {
        val mutants = parse("""{"files":[{"mutations":[{"status":"LIVED"}]}]}""")

        assertThat(mutants).containsExactly(Mutant("", 0, "", MutantStatus.SURVIVED))
    }

    @Test
    fun `skips the lines that start with a comment and keeps a slash pair inside a line`() {
        val mutants =
            parse(
                "{\n  // the files\n  \"files\": [{\"file_name\": \"http://a.go\",\n" +
                    "    \"mutations\": [{\"line\": 4, \"type\": \"ARITHMETIC_BASE\", \"status\": \"KILLED\"}]}]\n}"
            )

        assertThat(mutants).containsExactly(Mutant("http://a.go", 4, "ARITHMETIC_BASE", MutantStatus.KILLED))
    }

    @Test
    fun `skips the entries that are no file or no mutation`() {
        assertThat(parse("""{"files":[1,{"file_name":"a.go","mutations":["x"]}]}""")).isEmpty()
        assertThat(parse("[]")).isEmpty()
    }
}
