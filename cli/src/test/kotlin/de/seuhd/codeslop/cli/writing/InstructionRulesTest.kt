package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** Cases of the rules for instructions and briefs that the catalog examples do not cover. */
class InstructionRulesTest {
    @TempDir
    private lateinit var dir: Path

    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        text: String,
        context: WritingContext = WritingContext()
    ): List<Int> =
        Writing(listOf(rules.getValue(id)), context)
            .findings(Instructions.passages("SKILL.md", text), Detection.entries.toSet())
            .map { it.line }

    private fun words(count: Int) = (1..count).joinToString(" ") { "word" } + "."

    @Test
    fun `an abbreviation counts once at its first line, and a definition, the lists, or the glossary define it`() {
        val text =
            "Name the area RW.\n\nThe RW reviewer reports RW.\n\nWrite STE (Simplified Technical English), " +
                "and the TLA+ model.\n\nTemporal Logic of Actions (TLA+) and Java Persistence API (JPA) are " +
                "defined, and GLOSSARY.md is a file. JPA again.\n\nThe JSON of the API, a GET, the CIs, and PRs.\n"

        assertThat(found("define-abbreviations", text)).containsExactly(1)
        assertThat(found("define-abbreviations", text, WritingContext(glossary = setOf("RW")))).isEmpty()
        val names = "Ask the HSE office, and run the TLC checker.\n"
        val glossary = WritingContext(glossary = setOf("HSE examination office", "TLC"))
        assertThat(found("define-abbreviations", names)).containsExactly(1, 1)
        assertThat(found("define-abbreviations", names, glossary)).isEmpty()
        assertThat(found("define-abbreviations", "The XYZ (an unrelated text) stays.\n")).containsExactly(1)
        assertThat(
            found("define-abbreviations", "Use JS (JavaScript) here, and RDB (Relational Data Base).\n")
        ).isEmpty()
        assertThat(
            found(
                "define-abbreviations",
                "TLA+ (Temporal Logic of Actions), RD (Research & Development), " +
                    "and TDD (Test-Driven Development).\n\nABCDE stays undefined, and ABCDEF is a word.\n"
            )
        ).containsExactly(3)
    }

    @Test
    fun `a word in capitals that is no abbreviation, an identifier, and a code span do not give a finding`() {
        val text =
            "NEVER push, and never force. Each rule is an INVARIANT. Use FR-10, CC-BY-4.0, and UTF-8.\n\n" +
                "Run `PIT` and the tool/XY path, and keep MY_VAR and $" + "HOME.\n\n> A quote with QQ.\n"

        assertThat(found("define-abbreviations", text)).isEmpty()
        assertThat(found("define-abbreviations", "The XY and the XYs.\n")).containsExactly(1)
        assertThat(
            found("define-abbreviations", "A paragraph starts here\nand names the XY on its second line.\n")
        ).containsExactly(2)
        assertThat(found("define-abbreviations", "The AB2C ends, and the A2 stays.\n")).containsExactly(1)
    }

    @Test
    fun `a sentence of 26 to 35 words is a candidate, and the maximum of the repository ends the band`() {
        val text = "${words(25)}\n\n${words(26)}\n\n${words(35)}\n\n${words(36)}\n"

        assertThat(found("one-point-per-long-sentence", text)).containsExactly(3, 5)
        assertThat(found("sentence-within-word-limit", text)).containsExactly(7)
        assertThat(found("one-point-per-long-sentence", text, WritingContext(maxSentenceWords = 30))).containsExactly(3)
    }

    @Test
    fun `a passive with its actor, a colon after a subject, and a light verb of a thing do not give a candidate`() {
        assertThat(found("no-passive-without-actor", "The report is written by the skill.")).isEmpty()
        assertThat(found("no-passive-without-actor", "The report is written.")).containsExactly(1)
        assertThat(found("no-list-announcement", "The checks of the build are:\n\n- a\n- b\n")).isEmpty()
        assertThat(found("no-list-announcement", "They are:\n\n- a\n- b\n")).containsExactly(1)
        assertThat(found("no-light-verb-phrases", "Carry out a check of the links.")).containsExactly(1)
        assertThat(found("no-light-verb-phrases", "Provide the list of the links.")).isEmpty()
    }

    @Test
    fun `a compound adjective after a form of be does not give a candidate of a passive`() {
        assertThat(found("no-passive-without-actor", "The review must be read-only.")).isEmpty()
        assertThat(found("no-passive-without-actor", "The parser is built-in.")).isEmpty()
        assertThat(found("no-passive-without-actor", "The report is read.")).containsExactly(1)
    }

    @Test
    fun `the context of a repository holds the names of its glossary`() {
        val glossary =
            "# Glossary\n\n## Terms\n\n| Term | Definition | Code | Source |\n|---|---|---|---|\n" +
                "| decision record (ADR) | record of a decision | | |\n"
        Files.writeString(dir.resolve("GLOSSARY.md"), glossary)
        Files.createDirectories(dir.resolve("docs"))
        Files.writeString(dir.resolve("docs/terms.md"), glossary.replace("ADR", "DR"))

        assertThat(WritingContext.of(Config.EMPTY, dir).glossary).contains("decision record", "ADR")
        assertThat(WritingContext.of(config("[vocabulary]\nglossary = 'docs/terms.md'\n"), dir).glossary)
            .contains("DR")
            .doesNotContain("ADR")
        assertThat(WritingContext.of(config("[vocabulary]\nglossary = 'missing.md'\n"), dir).glossary).isEmpty()
        assertThat(WritingContext.of(Config.EMPTY, null).glossary).isEmpty()
        assertThat(WritingContext.of(config("[writing]\nmax-sentence-words = 30\n"), null).maxSentenceWords)
            .isEqualTo(30)
    }

    private fun config(toml: String) = Config(Toml.parse(toml))
}
