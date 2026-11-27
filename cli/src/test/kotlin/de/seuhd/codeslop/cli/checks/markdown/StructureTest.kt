package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

// code-slop: allow-file I1 the messages are the contract with the old checks, which the parity runs compare

/** The cases of `TextChecksTest` of coffee-kitty and campus-coffee-consumption for the changelog and the ADRs. */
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

    private fun adr(
        status: String,
        options: Int,
        bullet: String = "* "
    ): List<String> =
        listOf("# Which option?", "", "## Decision Metadata", "", "### Status", "") + status.lines() +
            listOf(
                "",
                "### Date",
                "",
                "2026-11-26",
                "",
                "### Involved",
                "",
                "${bullet}A Person",
                "",
                "## Context",
                ""
            ) +
            listOf("Text.", "", "## Considered Options", "") + (1..options).map { "${bullet}Option $it" } +
            listOf("", "## Decision(s)", "", "Text.", "", "## Consequences", "", "Text.")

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
        assertThat(check(adr("Accepted", 1))).containsExactly("the ADR considers 1 options, not 2 to 5 (test).")
        assertThat(check(adr("Accepted", 6))).containsExactly("the ADR considers 6 options, not 2 to 5 (test).")
    }

    @Test
    fun `without a maximum of options, the message names the minimum`() {
        val open = AdrStructure(template, settings.copy(maxOptions = null), "test")

        assertThat(open.check("doc/adr/002-two.md", adr("Accepted", 1), adrs).map { it.message })
            .containsExactly("the ADR considers 1 options, not at least 2 (test).")
    }

    @Test
    fun `a gap or a duplicate in the numbers of the ADRs fails`() {
        assertThat(AdrStructure.checkNumbering(adrs)).isEmpty()
        assertThat(
            AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/003-three.md")).map { it.toString() }
        ).containsExactly("doc/adr: the ADRs are numbered 001 to 003 without a gap or a duplicate.")
        assertThat(AdrStructure.checkNumbering(setOf("doc/adr/001-one.md", "doc/adr/001-two.md"))).hasSize(1)
    }
}
