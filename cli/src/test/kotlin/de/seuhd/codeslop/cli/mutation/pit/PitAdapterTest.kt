package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.xml.sax.SAXParseException
import java.nio.file.Files
import java.nio.file.Path

class PitAdapterTest {
    @TempDir
    lateinit var work: Path

    private fun parse(vararg mutations: String): List<Mutant> {
        val report = work.resolve("mutations.xml")
        Files.writeString(report, "<mutations>${mutations.joinToString("")}</mutations>")
        return PitAdapter().parse(report).mutants
    }

    @Test
    fun `names PIT and pitest, and adds the modes of the choice of the classes of a change and of its record`() {
        val adapter = PitAdapter()

        assertThat(adapter.names).contains("PIT", "pitest")
        assertThat(adapter.modes.map { it.flag })
            .containsExactly("--targets", "--list-unmutated", "--list-shard", "--list-reads", "--list-tests")
    }

    @ParameterizedTest
    @CsvSource(
        "KILLED, KILLED",
        "SURVIVED, SURVIVED",
        "NO_COVERAGE, NO_COVERAGE",
        "TIMED_OUT, TIMED_OUT",
        "MEMORY_ERROR, TIMED_OUT",
        "RUN_ERROR, INVALID",
        "NON_VIABLE, INVALID"
    )
    fun `maps each status of PIT`(
        status: String,
        expected: MutantStatus
    ) {
        assertThat(parse("<mutation status='$status'/>").single().status).isEqualTo(expected)
    }

    @Test
    fun `reads the first killing test when the report has no full mutation matrix`() {
        val mutant =
            parse(
                "<mutation status='KILLED'><killingTest> a.ATest.[method:first()] </killingTest>" +
                    "<succeedingTests>a.ATest.[method:other()]</succeedingTests></mutation>"
            ).single()

        assertThat(mutant.killingTests).containsExactly("a.ATest.[method:first()]")
        assertThat(mutant.coveringTests).containsExactly("a.ATest.[method:first()]", "a.ATest.[method:other()]")
    }

    @Test
    fun `reads the number of tests that ran on a mutant, or none without it`() {
        val mutants = parse("<mutation status='KILLED' numberOfTestsRun='7'/>", "<mutation status='SURVIVED'/>")

        assertThat(mutants.map { it.testsRun }).containsExactly(7, 0)
    }

    @Test
    fun `lists each covering test once and skips empty names`() {
        val mutant =
            parse(
                "<mutation status='KILLED'><killingTests>a.T.x| a.T.y |</killingTests>" +
                    "<succeedingTests>a.T.y|a.T.z</succeedingTests></mutation>"
            ).single()

        assertThat(mutant.killingTests).containsExactly("a.T.x", "a.T.y")
        assertThat(mutant.coveringTests).containsExactly("a.T.x", "a.T.y", "a.T.z")
    }

    @Test
    fun `names the file of a class in the default package and the short name of the mutator`() {
        val mutant =
            parse(
                "<mutation status='SURVIVED'><sourceFile>Main.kt</sourceFile><mutatedClass>MainKt</mutatedClass>" +
                    "<lineNumber> 7 </lineNumber><mutator>org.pitest.Math</mutator></mutation>"
            ).single()

        assertThat(mutant).isEqualTo(Mutant("Main.kt", 7, "Math", MutantStatus.SURVIVED, unit = "MainKt"))
    }

    @Test
    fun `reads line 0 when the line number is missing or no number`() {
        val mutants =
            parse("<mutation status='KILLED'/>", "<mutation status='KILLED'><lineNumber>x</lineNumber></mutation>")

        assertThat(mutants.map { it.line }).containsExactly(0, 0)
    }

    @Test
    fun `refuses a report with a document type declaration`() {
        val report = work.resolve("mutations.xml")
        Files.writeString(report, "<?xml version=\"1.0\"?><!DOCTYPE mutations [<!ENTITY a \"b\">]><mutations/>")

        assertThatThrownBy { PitAdapter().parse(report) }.isInstanceOf(SAXParseException::class.java)
    }
}
