package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

// code-slop: allow-file repeats-production-text the messages must match those of the old checks, which the parity
// runs compare

/** The cases of `TextChecksTest` in coffee-kitty and campus-coffee-consumption for the changelog and the ADRs. */
class StructureTest {
    private fun changelog(
        vararg body: String,
        lastReleaseBeforeCap: String? = null
    ): List<String> =
        ChangelogStructure(ChangelogSettings(2, lastReleaseBeforeCap), "test")
            .check("CHANGELOG.md", listOf("# Changelog", "") + body.flatMap { it.split("\n") })
            .map { it.toString() }

    @Test
    fun `a bullet of three lines fails, and a continuation after a blank line belongs to the bullet`() {
        val violations =
            changelog("## [Unreleased]", "", "### Added", "", "- one\n  two\n  three", "", "- four", "", "  five")

        assertThat(violations).containsExactly("CHANGELOG.md:7: the bullet has more than 2 lines (test).")
    }

    @Test
    fun `a blank line ends a bullet when the repository keeps that rule`() {
        val violations =
            ChangelogStructure(ChangelogSettings(2, null, blankLineEndsBullet = true), "test")
                .check(
                    "CHANGELOG.md",
                    listOf("# Changelog", "", "## [Unreleased]", "", "### Added", "", "- four", "", "  five")
                ).map { it.toString() }

        assertThat(violations).containsExactly(
            "CHANGELOG.md:9: a section holds only bullets ('- ') and their continuation lines (two spaces)."
        )
    }

    @Test
    fun `sections out of the order of Keep a Changelog fail, and the message names the latest section in order`() {
        val violations = changelog("## [Unreleased]", "", "### Fixed", "", "- a", "", "### Added", "", "### Security")

        assertThat(violations).containsExactly(
            "CHANGELOG.md:9: the sections of a version are Added, Changed, Deprecated, Removed, Fixed, Security, in " +
                "this order, each once.",
            "CHANGELOG.md:11: the section Fixed has no bullet.",
            "CHANGELOG.md:12: the section Security has no bullet."
        )
    }

    @Test
    fun `a version that is not older than the version above it fails`() {
        assertThat(changelog("## [1.0.0] - 2026-01-01", "", "## [1.1.0] - 2026-02-01"))
            .containsExactly("CHANGELOG.md:5: the version 1.1.0 is not older than the version above it.")
    }

    @Test
    fun `a release up to the cap may hold long bullets and an intro, and a later release may not`() {
        val body =
            arrayOf(
                "## [1.1.0] - 2026-02-01",
                "",
                "### Added",
                "",
                "- a\n  b\n  c",
                "",
                "## [1.0.0] - 2026-01-01",
                "",
                "An intro.",
                "",
                "### Added",
                "",
                "- a\n  b\n  c"
            )

        assertThat(changelog(*body, lastReleaseBeforeCap = "1.0.0")).containsExactly(
            "CHANGELOG.md:7: the bullet has more than 2 lines (test)."
        )
        assertThat(changelog(*body)).hasSize(3)
    }

    @Test
    fun `a section without a bullet fails at the end of the file and before the next version`() {
        assertThat(changelog("## [Unreleased]", "", "### Added"))
            .containsExactly("CHANGELOG.md:6: the section Added has no bullet.")
        assertThat(
            changelog("## [Unreleased]", "", "### Added", "", "## [1.0.0] - 2026-01-01", "", "### Added", "", "- a")
        ).containsExactly("CHANGELOG.md:7: the section Added has no bullet.")
    }

    @ParameterizedTest
    @ValueSource(strings = ["## 1.0.0 - 2026-01-01", "## [1.0.0]", "## [Unreleased] - 2026-01-01"])
    fun `a version heading without brackets, a release without a date, and a dated Unreleased fail`(heading: String) {
        assertThat(changelog(heading).map { it.substringBefore(" a version heading") })
            .containsExactly("CHANGELOG.md:3:")
    }

    @Test
    fun `a section that a version holds twice fails`() {
        assertThat(
            changelog("## [Unreleased]", "", "### Added", "", "- a", "", "### Added", "", "- b")
        ).containsExactly(
            "CHANGELOG.md:9: the sections of a version are Added, Changed, Deprecated, Removed, Fixed, Security, in " +
                "this order, each once."
        )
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

    private val settings = AdrSettings("doc/adr/template.md", 2, 5, mapOf("Context" to 1))
    private val structure = AdrStructure(template, settings, "test")
    private val adrs = setOf("doc/adr/001-one.md", "doc/adr/002-two.md")

    private fun check(lines: List<String>) = structure.check("doc/adr/002-two.md", lines, adrs).map { it.message }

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

        assertThat(check(adr("Approved", 2)).single()).startsWith("the status is one of Proposed/Rejected/Accepted")
        assertThat(check(missing).single()).endsWith("Each link names an existing ADR.")
        assertThat(check(adr("Accepted", 1))).containsExactly("the ADR has 1 considered options, not 2 to 5 (test).")
        assertThat(check(adr("Accepted", 6))).containsExactly("the ADR has 6 considered options, not 2 to 5 (test).")
    }

    @Test
    fun `without a maximum of options, the message names the minimum`() {
        val open = AdrStructure(template, settings.copy(maxOptions = null), "test")

        assertThat(open.check("doc/adr/002-two.md", adr("Accepted", 1), adrs).map { it.message })
            .containsExactly("the ADR has 1 considered options, not at least 2 (test).")
    }

    @Test
    fun `a status in a template at the root of the repository links the ADRs at the root`() {
        val root = AdrStructure(template, settings.copy(template = "template.md"), "test")
        val amended = adr("Accepted, amended by [ADR-001](001-one.md)", 2)

        assertThat(root.check("002-two.md", amended, setOf("001-one.md", "002-two.md"))).isEmpty()
        assertThat(root.check("002-two.md", amended, adrs).map { it.message }.single())
            .endsWith("Each link names an existing ADR.")
    }

    @Test
    fun `a missing status, a date of another form, and Involved without a bullet fail`() {
        assertThat(check(adr("", 2)).single()).startsWith("the status is one of Proposed/Rejected/Accepted")
        assertThat(check(adr("Accepted", 2, date = "26.11.2026"))).containsExactly("the date is YYYY-MM-DD.")
        assertThat(check(adr("Accepted", 2, involved = "A Person"))).containsExactly("Involved lists a person.")
    }

    @Test
    fun `a section with more lines than its limit fails, and a deeper heading belongs to the section`() {
        assertThat(check(adr("Accepted", 2, context = "One.\n\n### Detail\n\nTwo.")))
            .containsExactly("the section Context has 3 lines, more than 1 (test).")
    }

    @Test
    fun `a section on the first line of a file without a title counts its lines as well`() {
        val untitled = structure.check("doc/adr/002-two.md", listOf("## Context", "", "One.", "Two."), adrs)

        assertThat(untitled.map { it.message }).contains("the section Context has 2 lines, more than 1 (test).")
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
    fun `the name of an ADR is a number and kebab case`() {
        assertThat(structure.check("doc/adr/2-Two.md", adr("Accepted", 2), adrs).single().message)
            .startsWith("the name of an ADR matches")
    }

    @Test
    fun `only the configured bullet markers list a person and an option`() {
        val stars = AdrStructure(template, settings.copy(bullets = listOf("* ")), "test")

        assertThat(stars.check("doc/adr/002-two.md", adr("Accepted", 2, bullet = "- "), adrs).map { it.message })
            .containsExactly("Involved lists a person.", "the ADR has 0 considered options, not 2 to 5 (test).")
    }

    @Test
    fun `the headings inside an HTML comment do not count`() {
        val note = "Text.\n<!-- # A second title -->\n<!-- A note\n## Not a section\n-->"

        assertThat(check(adr("Accepted", 2, context = note))).isEmpty()
    }

    @Test
    fun `a status heading without a status line in the template allows any status, but not an empty one`() {
        val open = AdrStructure(template.filterNot { it.startsWith("Proposed/") }, settings, "test")

        assertThat(open.check("doc/adr/002-two.md", adr("Approved", 2), adrs)).isEmpty()
        assertThat(open.check("doc/adr/002-two.md", adr("", 2), adrs).single().message)
            .startsWith("the ADR has a status")
    }

    @Test
    fun `a gap or a duplicate in the numbers of the ADRs fails`() {
        assertThat(AdrStructure.checkNumbering(adrs)).isEmpty()
        assertThat(
            AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/003-three.md")).map { it.toString() }
        ).containsExactly("doc/adr: the ADRs are numbered 001 to 003 without a gap or a duplicate.")
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/001-two.md"))).hasSize(1)
    }

    @Test
    fun `a file without a number, such as the template, leaves the numbering alone`() {
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/template.md"))).isEmpty()
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/template.md", "doc/adr/001-one.md"))).isEmpty()
        assertThat(AdrStructure.checkNumbering(setOf("001-one.md", "002-two.md"))).isEmpty()
        assertThat(AdrStructure.checkNumbering(setOf("002-two.md"))).hasSize(1)
    }

    companion object {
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

        private val ADR = adr("Accepted", 2)
        private const val TITLE = "an ADR starts with its title as the only heading '# '."

        @JvmStatic
        fun headings(): List<Arguments> =
            listOf(
                Arguments.of("text before the title", listOf("Intro.") + ADR, listOf(TITLE)),
                Arguments.of("a second title", ADR + listOf("", "# Another title"), listOf(TITLE)),
                Arguments.of(
                    "a missing section",
                    ADR.filterNot { it == "## Decision(s)" },
                    listOf(
                        "the sections are ## Decision Metadata, ## Context, ## Considered Options, ## Decision(s), " +
                            "## Consequences, in this order, as in doc/adr/template.md."
                    )
                ),
                Arguments.of(
                    "another metadata heading",
                    ADR.map { if (it == "### Date") "### Decided" else it },
                    listOf(
                        "the metadata has the headings ### Status, ### Date, ### Involved, in this order.",
                        "the date is YYYY-MM-DD."
                    )
                )
            )
    }
}
