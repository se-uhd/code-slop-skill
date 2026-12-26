package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The templates of Michael Nygard and of MADR, which `architecture-decision-record` reads the same way as the template
 * of a consumer.
 */
class AdrTemplatesTest {
    private fun issues(
        template: String,
        records: Map<String, String>,
        minOptions: Int = 0
    ): List<Issue> {
        val files = (records + ("adr/template.md" to template)).mapValues { it.value.trimIndent().lines() }
        return MarkdownRules(null, AdrSettings("adr/template.md", minOptions)).check(files)
    }

    private fun check(
        template: String,
        records: Map<String, String>,
        minOptions: Int = 0
    ): List<String> = issues(template, records, minOptions).map { "${it.path} ${it.kind}" }

    private fun nygard(
        status: String = "Accepted",
        date: String = "Date: 2026-11-29"
    ) = "# 1. Record architecture decisions\n\n$date\n\n## Status\n\n$status\n\n## Context\n\nText.\n\n" +
        "## Decision\n\nText.\n\n## Consequences\n\nText."

    private fun madr(
        frontMatter: String = "status: accepted\ndate: 2026-11-29",
        options: Int = 2,
        sections: String = ""
    ) = "---\n$frontMatter\n---\n\n# Use Markdown Architectural Decision Records\n\n" +
        "## Context and Problem Statement\n\nText.\n\n## Considered Options\n\n" +
        (1..options).joinToString("\n") { "* Option $it" } + "\n\n## Decision Outcome\n\nText.\n$sections"

    @Test
    fun `a record of the template of Michael Nygard passes, with any status and a link to another record`() {
        val records =
            mapOf(
                "adr/0001-record.md" to nygard(),
                "adr/0002-use-x.md" to nygard("Superseded by [1](0001-record.md)")
            )

        assertThat(check(NYGARD, records)).isEmpty()
    }

    @Test
    fun `a record of the template of Nygard fails without a status, without a date, and with a link to no record`() {
        val records =
            mapOf(
                "adr/0001-a.md" to nygard(status = ""),
                "adr/0002-b.md" to nygard(date = "Date: 29.11.2026"),
                "adr/0003-c.md" to nygard(date = ""),
                "adr/0004-d.md" to nygard("Amended by [9](0009-missing.md)")
            )

        assertThat(check(NYGARD, records)).containsExactly(
            "adr/0001-a.md missing-status",
            "adr/0002-b.md malformed-date",
            "adr/0003-c.md malformed-date",
            "adr/0004-d.md missing-status"
        )
    }

    @Test
    fun `a record of the template of MADR passes with its front matter and its options`() {
        val records =
            mapOf(
                "adr/0001-use-markdown.md" to madr(),
                "adr/0002-use-x.md" to madr("status: \"superseded by ADR-0001\"\ndate: 2026-11-29")
            )

        assertThat(check(MADR, records)).isEmpty()
        assertThat(check(MADR, records, minOptions = 2)).isEmpty()
    }

    @Test
    fun `a record of MADR fails with a status of no template, a successor that does not exist, and a wrong date`() {
        val records =
            mapOf(
                "adr/0001-a.md" to madr("status: approved\ndate: 2026-11-29"),
                "adr/0002-b.md" to madr("status: superseded by ADR-0009\ndate: 2026-11-29"),
                "adr/0003-c.md" to madr("status: accepted\ndate: 29.11.2026"),
                "adr/0004-d.md" to madr("date: 2026-11-29"),
                "adr/0005-e.md" to madr("status: accepted"),
                "adr/0006-f.md" to madr(options = 1)
            )

        assertThat(check(MADR, records, minOptions = 2)).containsExactly(
            "adr/0001-a.md unknown-status",
            "adr/0002-b.md missing-status",
            "adr/0003-c.md malformed-date",
            "adr/0004-d.md missing-status",
            "adr/0005-e.md malformed-date",
            "adr/0006-f.md wrong-number-of-options"
        )
    }

    @Test
    fun `an optional element of the template may be missing, but it keeps its place`() {
        val more = "\n## Pros and Cons of the Options\n\nText.\n\n## More Information\n\nText.\n"
        val records =
            mapOf(
                "adr/0001-a.md" to madr(),
                "adr/0002-b.md" to madr(sections = more),
                "adr/0003-c.md" to madr(sections = "\n## More Information\n\nText.\n"),
                "adr/0004-d.md" to
                    madr(sections = "\n## More Information\n\nText.\n\n## Pros and Cons of the Options\n"),
                "adr/0005-e.md" to madr().replace("## Context and Problem Statement", "## Context"),
                "adr/0006-f.md" to madr("date: 2026-11-29")
            )

        assertThat(check(MADR_OPTIONAL, records))
            .containsExactly("adr/0004-d.md section-out-of-order", "adr/0005-e.md section-out-of-order")
    }

    @Test
    fun `a record may leave out an optional section of options, and a record with the section needs the minimum`() {
        val template =
            "# ADR-NNNN: {TITLE}\n\n## Status\n\n{STATUS}\n\n## Date\n\n{DATE}\n\n## Context\n\n" +
                "## Considered Options (optional)\n\n## Decision\n"
        val record = { options: String ->
            "# ADR-0001: A choice\n\n## Status\n\nAccepted\n\n## Date\n\n2026-11-29\n\n## Context\n\nText.\n\n" +
                "$options## Decision\n\nText."
        }
        val records =
            mapOf(
                "adr/0001-a.md" to record(""),
                "adr/0002-b.md" to record("## Considered Options\n\n* One\n\n"),
                "adr/0003-c.md" to record("## Considered Options\n\n* One\n* Two\n\n"),
                "adr/0004-d.md" to record("").replace("2026-11-29", "{DATE}")
            )

        assertThat(check(template, records, minOptions = 2))
            .containsExactly("adr/0002-b.md wrong-number-of-options", "adr/0004-d.md malformed-date")
    }

    @Test
    fun `the four digits of MADR and adr-tools number the records, and a gap names the numbers with four digits`() {
        val numbers = { paths: Set<String> ->
            val message = AdrStructure.checkNumbering(paths).single().message
            message.words().filter { it.all(Char::isDigit) }
        }

        assertThat(AdrStructure.checkNumbering(setOf("adr/0001-a.md", "adr/0002-b.md"))).isEmpty()
        assertThat(numbers(setOf("adr/0001-a.md", "adr/0003-c.md"))).containsOnly("0001", "0002", "0003")
        assertThat(numbers(setOf("adr/001-a.md", "adr/003-c.md"))).containsOnly("001", "002", "003")
    }

    @ParameterizedTest
    @ValueSource(strings = ["adr/0001-use-markdown.md", "adr/001-use-markdown.md", "adr/12345-a.md"])
    fun `the default name of a record has a number of three or more digits and a name in kebab case`(path: String) {
        assertThat(check(NYGARD, mapOf(path to nygard()))).doesNotContain("$path wrong-file-name")
    }

    @ParameterizedTest
    @ValueSource(strings = ["adr/1-use-markdown.md", "adr/0001-Use-Markdown.md", "adr/0001_use.md"])
    fun `a record without a number of three digits or a name in kebab case fails`(path: String) {
        assertThat(check(NYGARD, mapOf(path to nygard()))).containsOnlyOnce("$path wrong-file-name")
    }

    @Test
    fun `the group template keeps the link of a successor, and a bare ID does not replace it`() {
        val template = "# Title\n\n## Decision Metadata\n\n### Status\n\nProposed/Accepted/Superseded\n"
        val record = { status: String -> "# A\n\n## Decision Metadata\n\n### Status\n\n$status\n" }
        val records =
            mapOf(
                "adr/001-a.md" to record("Superseded by ADR-002"),
                "adr/002-b.md" to record("Superseded by [ADR-001](001-a.md)")
            )

        assertThat(check(template, records)).containsExactly("adr/001-a.md unknown-status")
    }

    @Test
    fun `a template without a status, a date, people, or options checks only its sections`() {
        val template = "# Title\n\n## Context\n\n## Decision\n"
        val complete = "# A\n\n## Context\n\nText.\n\n## Decision\n\nText."
        val withoutContext = "# A\n\n## Decision\n\nText."

        val passed = check(template, mapOf("adr/001-a.md" to complete))
        val failed = check(template, mapOf("adr/001-a.md" to withoutContext))

        assertThat(passed).isEmpty()
        assertThat(failed).containsExactly("adr/001-a.md section-out-of-order")
    }

    @Test
    fun `a status line of one word lists one status, and a line without words is a placeholder`() {
        val template = { line: String -> "# Title\n\n## Status\n\n$line\n" }
        val record = { status: String -> "# A\n\n## Status\n\n$status\n" }

        assertThat(check(template("Accepted"), mapOf("adr/001-a.md" to record("Approved"))))
            .containsExactly("adr/001-a.md unknown-status")
        assertThat(check(template("Accepted"), mapOf("adr/001-a.md" to record("Accepted")))).isEmpty()
        assertThat(check(template("..."), mapOf("adr/001-a.md" to record("Approved")))).isEmpty()
    }

    @Test
    fun `a bare ID in a status counts only where the template shows one`() {
        val template = { line: String -> "# Title\n\n## Status\n\n$line\n" }
        val record = mapOf("adr/001-a.md" to "# A\n\n## Status\n\nReplaced by ADR-9\n")

        assertThat(check(template("..."), record)).isEmpty()
        assertThat(check(template("Accepted/Superseded by ADR-001"), record))
            .containsExactly("adr/001-a.md missing-status")
    }

    @Test
    fun `the message of a wrong status names a successor and a bare ID only where the template has them`() {
        val template = { line: String -> "# Title\n\n## Status\n\n$line\n" }
        val record = mapOf("adr/001-a.md" to "# A\n\n## Status\n\nApproved\n")
        val message = { line: String -> issues(template(line), record).single().message }
        val forms = { line: String -> LATER_RECORD.findAll(message(line)).map { it.value }.toList() }

        assertThat(forms("Accepted/Rejected")).containsExactly("by [ADR-")
        assertThat(forms("Proposed/Accepted/Superseded")).containsExactly("by [ADR-", "by [ADR-")
        assertThat(forms("Proposed/Accepted/Superseded by ADR-001"))
            .containsExactlyInAnyOrder("by [ADR-", "by [ADR-", "by ADR-")
        assertThat(message("Accepted/Rejected")).doesNotContain("Superseded", "null")
        assertThat(message("Proposed/Accepted/Superseded")).contains("Superseded")
    }

    @Test
    fun `an optional marker of the template holds over a blank line`() {
        val template = "# Title\n\n## Context\n\n<!-- optional -->\n\n## Extra\n\n## Required\n"
        val record = { sections: String -> mapOf("adr/001-a.md" to "# A\n\n$sections") }

        assertThat(check(template, record("## Context\n\n## Required\n"))).isEmpty()
        assertThat(check(template, record("## Context\n\n## Extra\n\n## Required\n"))).isEmpty()
    }

    @Test
    fun `a placeholder in the front matter allows any status but an empty one, in single or double quotes`() {
        val template = "---\nstatus: STATUS\n---\n\n# Title\n\n## Context\n"
        val record = { status: String -> "---\n$status\n---\n\n# A\n\n## Context\n\nText." }

        assertThat(check(template, mapOf("adr/001-a.md" to record("status: 'draft'")))).isEmpty()
        assertThat(check(template, mapOf("adr/001-a.md" to record("status: \"\""))))
            .containsExactly("adr/001-a.md missing-status")
        assertThat(check(template, mapOf("adr/001-a.md" to "---\nstatus: draft\n\n# A\n\n## Context\n\nText.")))
            .containsExactly("adr/001-a.md wrong-title", "adr/001-a.md missing-status")
    }

    @Test
    fun `a bare ID names a record of the folder of the template only`() {
        val structure = AdrStructure(MADR.lines(), AdrSettings("adr/template.md"))
        val record = madr("status: superseded by ADR-0001\ndate: 2026-11-29").lines()

        assertThat(structure.check("adr/0002-b.md", record, setOf("adr/0001-a.md", "adr/0002-b.md"))).isEmpty()
        assertThat(
            structure
                .check("adr/0002-b.md", record, setOf("other/0001-a.md", "adr/0002-b.md"))
                .map { "${it.path} ${it.kind}" }
        ).containsExactly("adr/0002-b.md missing-status")
    }

    @Test
    fun `a date is the first line below its heading, and an optional key of the front matter may be missing`() {
        val template = "# Title\n\n## Status\n\nSTATUS\n\n## Date\n\nDATE\n"
        val record = "# A\n\n## Status\n\nAccepted\n\n## Date\n\n2026-11-29\nby the team\n"

        assertThat(check(template, mapOf("adr/001-a.md" to record))).isEmpty()
        assertThat(check(MADR_OPTIONAL, mapOf("adr/0001-a.md" to madr("status: accepted")))).isEmpty()
    }

    @Test
    fun `a template without options needs none, also with a minimum of options`() {
        assertThat(check(NYGARD, mapOf("adr/0001-a.md" to nygard()), minOptions = 2)).isEmpty()
    }

    @Test
    fun `a heading in a comment of the template is no section, and text after an optional marker ends it`() {
        val template =
            "# Title\n\n<!-- A note\n## Hidden\n-->\n\n## Context\n\n<!-- This is an optional element.\n" +
                "Feel free to remove. -->\n## Extra\n\n<!-- optional -->\n\nText.\n\n## Required\n"
        val record = { sections: String -> "# A\n\n$sections" }

        assertThat(check(template, mapOf("adr/001-a.md" to record("## Context\n\n## Required\n")))).isEmpty()
        assertThat(check(template, mapOf("adr/001-a.md" to record("## Context\n\n## Extra\n\n## Required\n"))))
            .isEmpty()
        assertThat(check(template, mapOf("adr/001-a.md" to record("## Hidden\n\n## Context\n\n## Required\n"))))
            .containsExactly("adr/001-a.md section-out-of-order")
        assertThat(check(template, mapOf("adr/001-a.md" to record("## Context\n"))))
            .containsExactly("adr/001-a.md section-out-of-order")
    }

    companion object {
        private val LATER_RECORD = Regex("""\bby \[?ADR-""")
        private const val NYGARD =
            "# NUMBER. TITLE\n\nDate: DATE\n\n## Status\n\nSTATUS\n\n## Context\n\nThe issue.\n\n## Decision\n\n" +
                "The change.\n\n## Consequences\n\nWhat becomes easier."
        private const val MADR =
            "---\nstatus: \"{proposed | rejected | accepted | deprecated | superseded by ADR-0123}\"\n" +
                "date: {YYYY-MM-DD when the decision was last updated}\n---\n\n# {short title}\n\n" +
                "## Context and Problem Statement\n\n{Describe the context.}\n\n## Considered Options\n\n" +
                "* {title of option 1}\n* {title of option 2}\n\n## Decision Outcome\n\nChosen option: {title}.\n"
        private const val MADR_OPTIONAL =
            "---\n# These are optional metadata elements. Feel free to remove any of them.\n" +
                "status: \"{proposed | rejected | accepted | deprecated | … | superseded by ADR-0123}\"\n" +
                "date: {YYYY-MM-DD when the decision was last updated}\n---\n\n# {short title}\n\n" +
                "## Context and Problem Statement\n\n{Describe the context.}\n\n" +
                "<!-- This is an optional element. Feel free to remove. -->\n## Decision Drivers\n\n* {driver}\n\n" +
                "## Considered Options\n\n* {title of option 1}\n\n## Decision Outcome\n\nChosen option: {title}.\n\n" +
                "<!-- This is an optional element. Feel free to remove. -->\n### Consequences\n\n* Good.\n\n" +
                "<!-- This is an optional element. Feel free to remove. -->\n## Pros and Cons of the Options\n\n" +
                "Text.\n\n<!-- This is an optional element. Feel free to remove. -->\n## More Information\n\nText.\n"
    }
}
