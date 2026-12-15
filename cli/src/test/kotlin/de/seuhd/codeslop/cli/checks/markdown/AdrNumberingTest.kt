package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * `decision-records-numbered-without-gaps` on a folder of records named by date: the records fail by default and pass
 * with `numbered: false`.
 */
class AdrNumberingTest {
    private fun violations(numbered: String): List<String> {
        val limits =
            MarkdownLimits.parse(
                "lineLength: 120\nfiles:\n  - path: adr/template.md\n    source: \"t\"\n" +
                    "  - glob: \"adr/2*.md\"\n    adr:\n      template: adr/template.md\n$numbered    source: \"s\"\n",
                "limits.yml"
            )
        val record = "# A decision\n\n## Context\n\nText.".lines()
        val files =
            mapOf(
                "adr/template.md" to "# Title\n\n## Context\n".lines(),
                "adr/20260101-one.md" to record,
                "adr/20260315-two.md" to record
            )
        return limits.check(files).map { it.toString() }
    }

    @Test
    fun `records named by date fail decision-records-numbered-without-gaps by default and pass with numbered false`() {
        assertThat(violations("")).singleElement().matches { "without a gap" in it }
        assertThat(violations("      numbered: false\n")).isEmpty()
        assertThat(violations("      numbered: true\n")).singleElement().matches { "without a gap" in it }
    }
}
