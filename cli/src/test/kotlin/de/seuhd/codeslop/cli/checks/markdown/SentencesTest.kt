package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The sentence count of a changelog bullet, over the whole bullet or over its first line, as textcheck in
 * mattermost-plugins counted the sentences.
 */
class SentencesTest {
    private val bullet =
        listOf(
            "# Changelog",
            "",
            "## [Unreleased]",
            "",
            "### Added",
            "",
            "- One. Two.",
            "  Three. Four."
        )

    private fun lines(firstLine: Boolean) =
        ChangelogStructure(
            ChangelogSettings(2, null, maxBulletSentences = 3, sentencesInFirstLine = firstLine),
            "test"
        ).check("CHANGELOG.md", bullet)
            .map { it.line }

    @Test
    fun `the whole bullet counts four sentences, and its first line two`() {
        assertThat(lines(firstLine = false)).containsExactly(7)
        assertThat(lines(firstLine = true)).isEmpty()
    }

    @Test
    fun `a code span, a link target, a quotation, and an abbreviation do not end a sentence`() {
        assertThat(Sentences.count("One. Two.")).isEqualTo(2)
        assertThat(Sentences.count("Run `a. b` now, e.g. with [the docs](x.y.md) and \"a. b\". Done.")).isEqualTo(2)
    }
}
