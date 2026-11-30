package de.seuhd.codeslop.cli.writing

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * `wrapLongParagraphs` wraps only the paragraphs and list items with a line over the width, keeps the words and code
 * spans, and leaves every other block of the Markdown file as it is.
 */
class LongParagraphsTest {
    @Test
    fun `returns a text without a line over the width unchanged`() {
        val text = "aa bb cc\ndd\n\n- ee ff\n  gg\n"

        assertThat(wrapLongParagraphs(text, width = 8)).isSameAs(text)
    }

    @Test
    fun `wraps a paragraph with a line over the width and keeps the paragraphs within it`() {
        val text = "aa bb\ncc\n\naa bb cc dd ee\nff\n\ngg hh\nii"

        assertThat(wrapLongParagraphs(text, width = 8))
            .isEqualTo("aa bb\ncc\n\naa bb cc\ndd ee ff\n\ngg hh\nii")
    }

    @Test
    fun `wraps a list item under its text and keeps the next item apart`() {
        val text = "- aa bb cc dd ee\n  ff\n- gg\n1. hh ii jj kk\n   ll\n"

        assertThat(wrapLongParagraphs(text, width = 10))
            .isEqualTo("- aa bb cc\n  dd ee ff\n- gg\n1. hh ii\n   jj kk\n   ll\n")
    }

    @Test
    fun `keeps the indent of a paragraph inside a list item`() {
        val text = "- aa\n\n  bb cc dd ee ff\n  gg"

        assertThat(wrapLongParagraphs(text, width = 10)).isEqualTo("- aa\n\n  bb cc dd\n  ee ff gg")
    }

    @Test
    fun `keeps a code span with a space on one line`() {
        val text = "aa `bb cc dd` ee\nff"

        assertThat(wrapLongParagraphs(text, width = 12)).isEqualTo("aa\n`bb cc dd`\nee ff")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "```\naa bb cc dd ee ff\n```",
            "~~~text\naa bb cc dd ee ff\n~~~",
            "# aa bb cc dd ee ff",
            "| aa | bb | cc | dd |",
            "> aa bb cc dd ee ff",
            "<!-- aa bb cc dd ee ff -->",
            "---\ndescription: aa bb cc dd ee ff\n---"
        ]
    )
    fun `leaves fenced code, headings, tables, block quotes, comments, and front matter as they are`(text: String) {
        assertThat(wrapLongParagraphs(text, width = 8)).isEqualTo(text)
    }

    @Test
    fun `wraps the paragraph after front matter and fenced code`() {
        val text = "---\nname: x\n---\n\n```\naa bb cc dd ee\n```\n\naa bb cc dd ee"

        assertThat(wrapLongParagraphs(text, width = 8))
            .isEqualTo("---\nname: x\n---\n\n```\naa bb cc dd ee\n```\n\naa bb cc\ndd ee")
    }
}
