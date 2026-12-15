package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

// code-slop: allow-file repeats-production-text the messages must match those of the old checks, which the parity
// runs compare
class MarkdownLimitsTest {
    private fun limits(yaml: String): MarkdownLimits = MarkdownLimits.parse(yaml.trimIndent(), "limits.yml")

    private fun check(
        yaml: String,
        files: Map<String, List<String>>
    ): List<String> = limits(yaml).check(files).map { it.toString() }

    @Test
    fun `a file at its limits passes, and one more line or character fails`() {
        val yaml =
            """
            lineLength: 10
            files:
              - glob: "*.md"
                maxLines: 5
                maxSectionLines: 2
                source: "test"
            """
        val files =
            mapOf(
                "exact.md" to listOf("# Head", "x", "y", "# Two", "0123456789"),
                "over.md" to listOf("# Head", "x", "y", "z", "# Two", "01234567890")
            )

        assertThat(check(yaml, files)).containsExactly(
            "over.md:6: the line has 11 characters, more than 10. Wrap it.",
            "over.md: 6 lines, more than 5 (test). ${MarkdownLimits.DEFAULT_MAX_LINES_ADVICE}",
            "over.md:1: the section has 3 lines, more than 2 (test)."
        )
    }

    @Test
    fun `only an entry with includeUnscopedRules counts the rule files without paths, also one without front matter`() {
        val limits =
            limits(
                """
                lineLength: 120
                files:
                  - path: CLAUDE.md
                    maxLines: 2
                    includeUnscopedRules: true
                    source: "test"
                  - path: AGENTS.md
                    maxLines: 2
                    source: "test"
                  - glob: ".claude/rules/*.md"
                    source: "test"
                """
            )
        val files =
            mapOf(
                "CLAUDE.md" to listOf("# Rules"),
                "AGENTS.md" to listOf("# Agents", "Text."),
                ".claude/rules/plain.md" to listOf("# Plain", "Text."),
                ".claude/rules/scoped.md" to listOf("---", "paths:", "  - \"src/**\"", "---")
            )

        assertThat(limits.check(files).map { it.toString() }).containsExactly(
            "CLAUDE.md: 3 lines with .claude/rules/plain.md, more than 2 (test). " +
                MarkdownLimits.DEFAULT_MAX_LINES_ADVICE
        )
        assertThat(listOf("CLAUDE.md", "AGENTS.md", "README.md").map(limits::includesUnscopedRules))
            .containsExactly(true, false, false)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changelogs")
    fun `the entry of the changelog sets the cap of the lines of a bullet and the last release before it`(
        entry: String,
        expected: List<String>
    ) {
        val yaml = "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n$entry"

        assertThat(check(yaml, mapOf("CHANGELOG.md" to CHANGELOG))).describedAs(entry).isEqualTo(expected)
    }

    @Test
    fun `an entry with adr checks each ADR against the template, and the numbers of the ADRs in a folder`() {
        val files = mapOf(TEMPLATE_PATH to TEMPLATE, "doc/adr/001-one.md" to adr(3), "doc/adr/003-three.md" to adr(4))

        assertThat(check(ADR_LIMITS, files)).containsExactly(
            "doc/adr/003-three.md: the ADR has 4 considered options, not 2 to 3 (adr limits).",
            "doc/adr: the ADRs are numbered 001 to 003 without a gap or a duplicate."
        )
    }

    @Test
    fun `an entry with adr whose template is not a Markdown file of the repository fails`() {
        assertThatThrownBy { limits(ADR_LIMITS).check(mapOf("doc/adr/001-one.md" to adr(2))) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("limits.yml names the missing template doc/adr/template.md.")
    }

    @Test
    fun `includeUnscopedRules counts the rule files of the folder that the limits get`() {
        val yaml =
            "files:\n  - path: CLAUDE.md\n    maxLines: 2\n    includeUnscopedRules: true\n    source: \"test\"\n"
        val files =
            mapOf(
                "CLAUDE.md" to listOf("# Rules"),
                "agent-rules/a.md" to listOf("# A", "Text."),
                ".claude/rules/b.md" to listOf("# B")
            )
        val limits = MarkdownLimits.parse(yaml, "limits.yml", rules = "agent-rules/")

        assertThat(limits.check(files).filter { it.path == "CLAUDE.md" }.map { it.message })
            .singleElement()
            .asString()
            .startsWith("3 lines with agent-rules/a.md,")
    }

    @Test
    fun `a limits file without lineLength allows 120 characters, as short-prose-lines requires`() {
        val files = mapOf("a.md" to listOf("x".repeat(120), "y".repeat(121)))

        assertThat(limits("files:\n  - glob: \"*.md\"\n    source: \"test\"\n").check(files).map { it.line })
            .containsExactly(2)
        assertThat(limits("files:\n  - glob: \"*.md\"\n    source: \"test\"\n").lineLength).isEqualTo(120)
    }

    @Test
    fun `an entry without a source fails`() {
        assertThatThrownBy { limits("lineLength: 120\nfiles:\n  - path: README.md\n") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("An entry of limits.yml has no source.")
    }

    @Test
    fun `a value of the wrong type fails with the file, the entry, and the key`() {
        assertThatThrownBy {
            limits(
                "lineLength: 120\nfiles:\n  - glob: \"**\"\n    maxLines: \"200\"\n    source: test\n"
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContainingAll("limits.yml", "entry 1", "maxLines")
    }

    companion object {
        private const val TEMPLATE_PATH = "doc/adr/template.md"
        private const val ADR_LIMITS =
            """
            lineLength: 120
            files:
              - path: doc/adr/template.md
                source: "test"
              - glob: "doc/adr/*.md"
                adr:
                  template: doc/adr/template.md
                  minOptions: 2
                  maxOptions: 3
                  maxSectionLines:
                    Context: 1
                source: "adr limits"
            """
        private val TEMPLATE =
            listOf("# Title", "", "## Decision Metadata", "", "### Status", "", "Proposed/Accepted/Superseded") +
                listOf("", "### Date", "", "### Involved", "", "## Context", "", "## Considered Options")
        private val CHANGELOG =
            listOf("# Changelog", "", "## [1.0.0] - 2026-01-01", "", "### Added", "", "- one", "  two")

        private fun adr(options: Int): List<String> =
            buildList {
                addAll(listOf("# Which option?", "", "## Decision Metadata", "", "### Status", ""))
                addAll(listOf("Accepted", "", "### Date"))
                addAll(listOf("", "2026-11-26", "", "### Involved", "", "- A Person"))
                addAll(listOf("", "## Context", "", "Text.", ""))
                addAll(listOf("## Considered Options", ""))
                addAll((1..options).map { "- Option $it" })
            }

        @JvmStatic
        fun changelogs(): List<Arguments> {
            val capped = listOf("CHANGELOG.md:7: the bullet has more than 1 lines (test).")
            return listOf(
                Arguments.of("    changelog: true\n    maxBulletLines: 1\n", capped),
                Arguments.of("    changelog: true\n", emptyList<String>()),
                Arguments.of("    changelog:\n      maxBulletLines: 1\n", capped),
                Arguments.of(
                    "    changelog:\n      maxBulletLines: 1\n      lastReleaseBeforeCap: \"1.0.0\"\n",
                    emptyList<String>()
                ),
                Arguments.of("    changelog: false\n    maxBulletLines: 1\n", emptyList<String>())
            )
        }
    }
}
