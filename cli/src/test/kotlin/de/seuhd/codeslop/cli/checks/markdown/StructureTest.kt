package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The cases of `TextChecksTest` in coffee-kitty and campus-coffee-consumption for the changelog and the ADRs. */
class StructureTest {
    private fun issues(
        vararg body: String,
        lastUncheckedRelease: String? = null
    ): List<Issue> =
        ChangelogStructure(ChangelogSettings(lastUncheckedRelease))
            .check("CHANGELOG.md", listOf("# Changelog", "") + body.flatMap { it.split("\n") })

    private fun changelog(
        vararg body: String,
        lastUncheckedRelease: String? = null
    ): List<String> =
        issues(*body, lastUncheckedRelease = lastUncheckedRelease).map { "${it.path}:${it.line} ${it.kind}" }

    @Test
    fun `a continuation after a blank line belongs to the bullet, and a line indented by three spaces fails`() {
        val bullets = arrayOf("- one\n  two\n  three", "", "- four", "", "  five", "   six")
        val issues = changelog("## [Unreleased]", "", "### Added", "", *bullets)

        assertThat(issues).containsExactly("CHANGELOG.md:14 line-outside-bullet")
    }

    @Test
    fun `an indented line before the first bullet of a section fails, and a link reference definition passes`() {
        val issues =
            changelog(
                "## [Unreleased]",
                "",
                "### Added",
                "",
                "  stray",
                "- a",
                "",
                "[unreleased]: https://example.org/x"
            )

        assertThat(issues).containsExactly("CHANGELOG.md:7 line-outside-bullet")
    }

    @Test
    fun `sections out of the order of Keep a Changelog fail, and the message names the latest section in order`() {
        val body = arrayOf("## [Unreleased]", "", "### Fixed", "", "- a", "", "### Added", "", "### Security")

        assertThat(changelog(*body)).containsExactly(
            "CHANGELOG.md:9 misplaced-section",
            "CHANGELOG.md:11 empty-section",
            "CHANGELOG.md:12 empty-section"
        )
        assertThat(issues(*body)[1].message).contains("Fixed").doesNotContain("Added")
    }

    @Test
    fun `a version that is not older than the version above it fails`() {
        assertThat(changelog("## [1.0.0] - 2026-01-01", "", "## [1.1.0] - 2026-02-01"))
            .containsExactly("CHANGELOG.md:5 version-out-of-order")
        assertThat(changelog("## [1.0.0] - 2026-01-01", "", "## [1.0.0] - 2025-12-01"))
            .containsExactly("CHANGELOG.md:5 version-out-of-order")
    }

    @Test
    fun `a release up to the last unchecked release may hold an intro and any sections, and a later one may not`() {
        val body =
            arrayOf(
                "## [1.1.0] - 2026-02-01",
                "",
                "An intro.",
                "",
                "### Added",
                "",
                "- a",
                "",
                "## [1.0.0] - 2026-01-01",
                "",
                "An intro.",
                "",
                "### Notes",
                "",
                "### Added"
            )

        assertThat(changelog(*body, lastUncheckedRelease = "1.0.0"))
            .containsExactly("CHANGELOG.md:5 line-outside-bullet")
        assertThat(changelog(*body)).containsExactly(
            "CHANGELOG.md:5 line-outside-bullet",
            "CHANGELOG.md:13 line-outside-bullet",
            "CHANGELOG.md:15 misplaced-section",
            "CHANGELOG.md:18 empty-section"
        )
    }

    @Test
    fun `a section without a bullet fails at the end of the file and before the next version`() {
        assertThat(changelog("## [Unreleased]", "", "### Added"))
            .containsExactly("CHANGELOG.md:6 empty-section")
        assertThat(
            changelog("## [Unreleased]", "", "### Added", "", "## [1.0.0] - 2026-01-01", "", "### Added", "", "- a")
        ).containsExactly("CHANGELOG.md:7 empty-section")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "## 1.0.0 - 2026-01-01",
            "## [1.0.0]",
            "## [Unreleased] - 2026-01-01",
            " ## [1.0.0] - 2026-01-01",
            "##  [1.0.0] - 2026-01-01"
        ]
    )
    fun `a version heading in any other form than the accepted one fails`(heading: String) {
        assertThat(changelog(heading)).containsExactly("CHANGELOG.md:3 malformed-version-heading")
    }

    @Test
    fun `a version heading in another form fails, except an underlined or an indented one in an unchecked release`() {
        val underlined = arrayOf("[1.0.0] - 2026-01-01", "---")

        assertThat(changelog(*underlined)).containsExactly("CHANGELOG.md:3 malformed-version-heading")
        assertThat(changelog("[1.0.0] - 2026-01-01", "The first", "---"))
            .containsExactly("CHANGELOG.md:3 malformed-version-heading")
        assertThat(changelog("## [1.1.0] - 2026-02-01", "", *underlined, lastUncheckedRelease = "1.1.0")).isEmpty()
        assertThat(changelog(*underlined, "Text", " ## 0.9.0", "Text", lastUncheckedRelease = "1.0.0")).isEmpty()
        assertThat(
            changelog(" ## [1.0.0] - 2026-01-01", "a", "##  [0.9.0] - 2025-12-01", lastUncheckedRelease = "1.0.0")
        ).containsExactly("CHANGELOG.md:5 malformed-version-heading")
        assertThat(changelog(*underlined, "a", "", "[v0.9.0]", "---", "a", lastUncheckedRelease = "1.0.0")).isEmpty()
        assertThat(changelog("## [1.1.0] - 2026-02-01", "", "[1.0.0]", "---", "a", lastUncheckedRelease = "1.0.0"))
            .isEmpty()
        assertThat(changelog(*underlined, "", "## [1.1.0] - 2026-02-01", "a", lastUncheckedRelease = "1.0.0"))
            .containsExactly("CHANGELOG.md:6 version-out-of-order", "CHANGELOG.md:7 line-outside-bullet")
        assertThat(changelog("[Next]", "---", "", "## [1.0.0] - 2026-01-01", lastUncheckedRelease = "1.0.0"))
            .containsExactly("CHANGELOG.md:3 malformed-version-heading")
    }

    @Test
    fun `a template in a comment or a code block is no version heading`() {
        val template = arrayOf("## [<version>] - YYYY-MM-DD", "### Added", "- a")
        val release = arrayOf("", "## [1.0.0] - 2026-01-01", "", "### Added", "", "- a")

        assertThat(changelog("<!--", *template, "-->", *release)).isEmpty()
        assertThat(changelog("```markdown", *template, "    ```text", "```", *release)).isEmpty()
        assertThat(changelog("<p>Logo</p>", "  <!--", *template, "--> a", *release)).isEmpty()
        assertThat(changelog("````markdown", *template, "```text", "a", "```", "````", *release)).isEmpty()
        assertThat(changelog("~~~markdown", *template, "```text", "a", "```", "~~~", *release)).isEmpty()
        assertThat(changelog("- a", "  ```sh", "  b", "", "```markdown", *template, "```", *release)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["<!-- The format", "```markdown", "<details>", "<br>"])
    fun `reads the versions after a block that no line closes`(line: String) {
        assertThat(changelog(line, "## 1.0.0", "### Added"))
            .containsExactly("CHANGELOG.md:4 malformed-version-heading", "CHANGELOG.md:6 empty-section")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "<!-- a\n## 1.0.0\n<!-- b -->",
            "```\n## 1.0.0\n``` {.sh}\nb\n```",
            "```\n## 1.0.0\n- b\n  ```text\n  c\n  ```",
            "```\n## 1.0.0\n```\nb\n```"
        ]
    )
    fun `reads the versions between an open block and the end of a later one`(text: String) {
        assertThat(changelog(text)).contains("CHANGELOG.md:4 malformed-version-heading")
    }

    @ParameterizedTest
    @CsvSource("<!--, -->", "```, ```")
    fun `a quoted version heading does not date the last unchecked release`(
        open: String,
        close: String
    ) {
        val releases = arrayOf("## [1.0-b] - 2026-02-01", "Text", "", "## [1.0-a] - 2026-01-01", "")

        assertThat(changelog(*releases, open, "## [1.0-a] - 2026-12-01", close, lastUncheckedRelease = "1.0-a"))
            .containsExactly("CHANGELOG.md:4 line-outside-bullet")
    }

    @Test
    fun `an underlined version heading dates the last unchecked release`() {
        val releases = arrayOf("## [1.0-b] - 2026-02-01", "Text", "", "[1.0-a] - 2026-01-01", "---", "")

        assertThat(changelog(*releases, "## [1.0-c] - 2025-12-01", "Text", lastUncheckedRelease = "1.0-a"))
            .containsExactly("CHANGELOG.md:4 line-outside-bullet")
    }

    @Test
    fun `an ADR may wrap the title of a section of the template`() {
        val template = "# Title\n\n## Context and Problem\n\nText.\n\n## Decision\n\nText.".lines()
        val record = "# Title\n\nContext and\nProblem\n---\n\nText.\n\n## Decision\n\nText.".lines()

        assertThat(
            AdrStructure(template, AdrSettings("doc/adr/template.md", 2, 5)).check("doc/adr/002-a.md", record, setOf())
        ).isEmpty()
    }

    @Test
    fun `a section that a version holds twice fails`() {
        assertThat(
            changelog("## [Unreleased]", "", "### Added", "", "- a", "", "### Added", "", "- b")
        ).containsExactly("CHANGELOG.md:9 misplaced-section")
    }

    private val template =
        """
        # Title

        ## Decision Metadata

        ### Status

        Proposed/Rejected/Accepted/Deprecated/Superseded

        ### Date

        ### Involved

        ## Context

        ## Considered Options

        ## Decision(s)

        ## Consequences
        """.trimIndent().lines()

    private val settings = AdrSettings("doc/adr/template.md", 2, 5)
    private val structure = AdrStructure(template, settings)
    private val adrs = setOf("doc/adr/001-one.md", "doc/adr/002-two.md")

    private fun check(lines: List<String>) = structure.check("doc/adr/002-two.md", lines, adrs).map { it.kind }

    @Test
    fun `a status of the template, an amended status on two lines, and a superseded status pass`() {
        val amended = adr("Accepted, amended by [ADR-001](001-one.md), amended by\n[ADR-002](002-two.md)", 2)

        assertThat(check(adr("Accepted", 2))).isEmpty()
        assertThat(check(amended)).isEmpty()
        assertThat(check(adr("Superseded by [ADR-002](002-two.md)", 5, bullet = "- "))).isEmpty()
    }

    @Test
    fun `an unknown status, a link to a missing ADR, and too few or too many options fail`() {
        val missing = adr("Accepted, amended by [ADR-003](003-three.md)", 2)

        assertThat(check(adr("Approved", 2))).containsExactly("unknown-status")
        assertThat(check(missing)).containsExactly("missing-status")
        assertThat(check(adr("Accepted", 1))).containsExactly("wrong-number-of-options")
        assertThat(check(adr("Accepted", 6))).containsExactly("wrong-number-of-options")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "````\n```\n## Text\n<!-- a\n````",
            "~~~\n```\n## Text\n<!-- a\n~~~",
            "```\n``` text\n## Text\n<!-- a\n```",
            "```a``` starts a line of prose.",
            "Text.\n\n    ```\n\nText.",
            "* Item\n\n  ```\n  ## Text\n  <!-- a"
        ]
    )
    fun `a code block starts and ends where CommonMark starts and ends it`(context: String) {
        assertThat(check(adr("Accepted", 2, context = context))).isEmpty()
        assertThat(check(adr("Accepted", 2, context = "$context\n\n## Text"))).containsExactly("section-out-of-order")
    }

    @ParameterizedTest
    @ValueSource(strings = [" ## Context ", "## Context ##", "Context\n---"])
    fun `finds a heading in each form of CommonMark`(heading: String) {
        val lines = replaced("## Context", heading)

        assertThat(check(lines)).isEmpty()
        assertThat(check(lines + listOf("", "Another title", "==="))).containsExactly(TITLE)
        assertThat(AdrStructure(lines, settings).check("doc/adr/002-two.md", ADR, adrs)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["## Context#", "Context #\n---", "Context\nof the change\n---"])
    fun `compares the whole title of a heading`(heading: String) {
        assertThat(check(replaced("## Context", heading))).containsExactly("section-out-of-order")
    }

    @Test
    fun `counts no bullet of a code block as an option`() {
        val options = "## Considered Options"

        assertThat(check(replaced(options, "$options\n\n```\n" + "* Option\n".repeat(5) + "```"))).isEmpty()
    }

    @Test
    fun `reads the status below an underlined heading`() {
        val underlined = AdrStructure("# Title\n\nStatus\n---\n\nAccepted/Rejected".lines(), settings)
        val records = listOf("Accepted", "Approved").map { "# Title\n\nStatus\n---\n\n$it".lines() }

        assertThat(records.map { lines -> underlined.check("doc/adr/002-two.md", lines, adrs).map { it.kind } })
            .containsExactly(emptyList(), listOf("unknown-status"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "<details>\n<summary>Script</summary>\n```sh\n# Print the date\n## Text\n```\n</details>",
            "<div>\n## Text\n</div>",
            "* a\n\n  ## Text",
            "    # Print the date\n    ## Text\n    <!-- a",
            "> ## Text",
            "#1 is the first issue."
        ]
    )
    fun `takes no line of an HTML block, a quote, indented code, or a paragraph for a heading`(context: String) {
        val template = AdrStructure(adr("Accepted", 2, context = context), settings)

        assertThat(template.check("doc/adr/002-two.md", ADR, adrs)).isEmpty()
        assertThat(check(adr("Accepted", 2, context = context))).isEmpty()
        assertThat(check(adr("Accepted", 2, context = "$context\n\n## Text"))).containsExactly("section-out-of-order")
    }

    @Test
    fun `without a maximum of options, the message names the minimum`() {
        val open = AdrStructure(template, AdrSettings("doc/adr/template.md", 2))

        val issue = open.check("doc/adr/002-two.md", adr("Accepted", 1), adrs).single()

        assertThat(issue.kind).isEqualTo("wrong-number-of-options")
        assertThat(valuesIn(issue.message, "1", "2", "null")).containsExactly("1", "2")
    }

    @Test
    fun `a status in a template at the root of the repository links the ADRs at the root`() {
        val root = AdrStructure(template, AdrSettings("template.md", 2, 5))
        val amended = adr("Accepted, amended by [ADR-001](001-one.md)", 2)

        assertThat(root.check("002-two.md", amended, setOf("001-one.md", "002-two.md"))).isEmpty()
        assertThat(root.check("002-two.md", amended, adrs).map { it.kind }).containsExactly("missing-status")
    }

    @Test
    fun `a missing status, a date of another form, and Involved without a bullet fail`() {
        assertThat(check(adr("", 2))).containsExactly("missing-status")
        assertThat(check(adr("Accepted", 2, date = "26.11.2026"))).containsExactly("malformed-date")
        assertThat(check(adr("Accepted", 2, involved = "A Person"))).containsExactly("missing-person")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("headings")
    fun `an ADR whose headings differ from the template fails`(
        name: String,
        lines: List<String>,
        expected: List<String>
    ) {
        assertThat(check(lines)).describedAs(name).isEqualTo(expected)
    }

    @Test
    fun `an ADR without a section of the template names the sections of the template`() {
        val missing = ADR.filterNot { it == "## Decision(s)" }

        val issue = structure.check("doc/adr/002-two.md", missing, adrs).single()

        assertThat(issue.kind).isEqualTo("section-out-of-order")
        assertThat(issue.message).contains("## Context", "## Considered Options", "## Decision(s)", "## Consequences")
    }

    @Test
    fun `the name of an ADR is a number and kebab case`() {
        assertThat(structure.check("doc/adr/2-Two.md", adr("Accepted", 2), adrs).map { it.kind })
            .containsExactly("wrong-file-name")
    }

    @Test
    fun `only a hyphen or an asterisk with a space marks a bullet that lists a person and an option`() {
        assertThat(
            check(adr("Accepted", 2, bullet = "+ "))
        ).containsExactly("missing-person", "wrong-number-of-options")
    }

    @Test
    fun `the headings inside an HTML comment do not count`() {
        val note = "Text.\n<!-- # A second title -->\n<!-- A note\n## Not a section\n-->"

        assertThat(check(adr("Accepted", 2, context = note))).isEmpty()
    }

    @Test
    fun `a status heading without a status line in the template allows any status, but not an empty one`() {
        val open = AdrStructure(template.filterNot { it.startsWith("Proposed/") }, settings)

        assertThat(open.check("doc/adr/002-two.md", adr("Approved", 2), adrs)).isEmpty()
        assertThat(open.check("doc/adr/002-two.md", adr("", 2), adrs).map { it.kind }).containsExactly("missing-status")
    }

    @Test
    fun `a gap or a duplicate in the numbers of the ADRs fails`() {
        assertThat(AdrStructure.checkNumbering(adrs)).isEmpty()
        assertThat(
            AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/003-three.md")).map { it.path to it.kind }
        ).containsExactly("doc/adr" to "skipped-adr-number")
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/001-two.md")).map { it.kind })
            .containsExactly("duplicate-adr-number")
        assertThat(
            AdrStructure
                .checkNumbering(
                    setOf("doc/adr/001-a.md", "doc/adr/001-b.md", "doc/adr/003-c.md")
                ).map { it.kind }
        ).containsExactly("skipped-adr-number", "duplicate-adr-number")
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/000-a.md", "doc/adr/001-b.md")).map { it.kind })
            .containsExactly("skipped-adr-number")
    }

    @Test
    fun `names a missing, an outside, and a duplicate number with the digits of the longest number`() {
        val gap = AdrStructure.checkNumbering(setOf("doc/adr/1-a.md", "doc/adr/003-c.md")).single()
        val outside = AdrStructure.checkNumbering(setOf("doc/adr/000-a.md", "doc/adr/1-b.md")).single()
        val twice =
            AdrStructure
                .checkNumbering(setOf("doc/adr/1-a.md", "doc/adr/2-b.md", "doc/adr/02-c.md", "doc/adr/003-d.md"))
                .single()

        assertThat(listOf(gap.kind, outside.kind, twice.kind))
            .containsExactly("skipped-adr-number", "skipped-adr-number", "duplicate-adr-number")
        assertThat(gap.message).contains("002")
        assertThat(outside.message).contains("000")
        assertThat(twice.message).contains("002")
    }

    @Test
    fun `a number with more digits than an Int, such as a timestamp, counts as any other number`() {
        val timestamp = "doc/adr/20240101120000-a.md"
        val amended = adr("Accepted, amended by [ADR-20240101120000](20240101120000-a.md)", 2)
        val bare =
            AdrStructure(
                template.map { if (it.startsWith("Proposed/")) "Proposed/Accepted/Superseded by ADR-001" else it },
                settings
            )

        val gap = AdrStructure.checkNumbering(setOf(timestamp)).single()

        assertThat(gap.kind).isEqualTo("skipped-adr-number")
        assertThat(gap.message).contains("00000000000001")
        assertThat(structure.check("doc/adr/002-two.md", amended, adrs + timestamp)).isEmpty()
        assertThat(bare.check("doc/adr/002-two.md", adr("Superseded by ADR-20240101120000", 2), adrs + timestamp))
            .isEmpty()
    }

    @Test
    fun `a file without a number, such as the template, leaves the numbering alone`() {
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/template.md"))).isEmpty()
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/template.md", "doc/adr/001-one.md"))).isEmpty()
        assertThat(AdrStructure.checkNumbering(setOf("001-one.md", "002-two.md"))).isEmpty()
        assertThat(
            AdrStructure.checkNumbering(setOf("002-two.md")).map { it.kind }
        ).containsExactly("skipped-adr-number")
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads a status line of 2,000,000 openers of a link that never closes in linear time`() {
        val statuses = listOf("[", "[a](").map { "Accepted, amended by " + it.repeat(LONG / it.length) }

        val [found, work] = withCpuTime { statuses.map { check(adr(it, 2)).single() } }

        assertThat(found).containsOnly("unknown-status")
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    companion object {
        private const val LINEAR_SECONDS = 10L
        private const val LONG = 2_000_000

        private fun adr(
            status: String,
            options: Int,
            bullet: String = "* ",
            date: String = "2026-11-26",
            involved: String = "${bullet}A Person",
            context: String = "Text."
        ): List<String> =
            buildList {
                addAll(listOf("# Which option?", "", "## Decision Metadata", "", "### Status", ""))
                addAll(status.lines())
                addAll(listOf("", "### Date", "", date, "", "### Involved", "", involved, "", "## Context", ""))
                addAll(context.lines())
                addAll(listOf("", "## Considered Options", ""))
                addAll((1..options).map { "${bullet}Option $it" })
                addAll(listOf("", "## Decision(s)", "", "Text.", "", "## Consequences", "", "Text."))
            }

        private fun replaced(
            heading: String,
            text: String
        ): List<String> = ADR.flatMap { if (it == heading) text.lines() else listOf(it) }

        private val ADR = adr("Accepted", 2)
        private const val TITLE = "wrong-title"

        @JvmStatic
        fun headings(): List<Arguments> =
            listOf(
                Arguments.of("text before the title", listOf("Intro.") + ADR, listOf(TITLE)),
                Arguments.of("a second title", ADR + listOf("", "# Another title"), listOf(TITLE)),
                Arguments.of(
                    "a missing section",
                    ADR.filterNot { it == "## Decision(s)" },
                    listOf("section-out-of-order")
                ),
                Arguments.of(
                    "another metadata heading",
                    ADR.map { if (it == "### Date") "### Decided" else it },
                    listOf("wrong-metadata-heading", "malformed-date")
                )
            )
    }
}
