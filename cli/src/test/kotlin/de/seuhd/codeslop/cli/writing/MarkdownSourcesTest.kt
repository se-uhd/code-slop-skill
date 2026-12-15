package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The blocks of a Markdown file around HTML, GitHub alerts, tables of avoided words, and indented code. */
class MarkdownSourcesTest {
    private fun blocks(vararg lines: String) =
        Sources.markdown("a.md", lines.toList()).map { Triple(it.line, it.role, it.lines) }

    @Test
    fun `an HTML comment or a pre block over several lines ends the paragraph before it and does not hold text`() {
        assertThat(blocks("First", "<!--", "hidden", "-->", "second"))
            .containsExactly(
                Triple(1, Passage.Role.TEXT, listOf("First")),
                Triple(5, Passage.Role.TEXT, listOf("second"))
            )
        assertThat(blocks("Text", "<pre>", "a b", "</pre>", "after").map { it.third })
            .containsExactly(listOf("Text"), listOf("after"))
        assertThat(blocks("<p>Run <code>a b</code> now.</p>", "", "<br>").map { it.third })
            .containsExactly(listOf("Run `X` now."))
    }

    @Test
    fun `a GitHub alert starts a paragraph of the writer, and the quotation after it is a quotation`() {
        assertThat(blocks("Text", "> [!NOTE]", "> It works.", ">", "> More.", "", "> A quote."))
            .containsExactly(
                Triple(1, Passage.Role.TEXT, listOf("Text")),
                Triple(3, Passage.Role.TEXT, listOf("It works.")),
                Triple(5, Passage.Role.TEXT, listOf("More.")),
                Triple(7, Passage.Role.QUOTE, listOf("A quote."))
            )
    }

    @Test
    fun `a table of avoided words quotes its first column until a line of text ends it`() {
        val tables =
            blocks(
                "| Avoid | Use |",
                "|---|---|",
                "| the first of the words | b |",
                "text",
                "| Note | Def |",
                "|---|---|",
                "| The tool reads the file. | y |"
            )

        assertThat(tables.map { it.third.single() }).containsExactly(
            "| X | Use |",
            "| X | b |",
            "text",
            "| Note | Def |",
            "| The tool reads the file. | y |"
        )
    }

    @Test
    fun `an indented block is code only after a blank line outside a list`() {
        val lines =
            listOf("- item", "  continued", "", "    more of the item", "", "Text", "", "    code", "    more code")

        assertThat(MarkdownLines(lines).text(indented = true).map { it.first }).containsExactly(0, 1, 2, 3, 4, 5, 6)
        assertThat(MarkdownLines(lines).text().map { it.first }).hasSize(lines.size)
    }

    @Test
    fun `an indented block right after a fenced block is code, also when the fence follows a paragraph or a list`() {
        val lines =
            listOf("Run:", "```sh", "make", "```", "    after a paragraph", "") +
                listOf("- item", "```", "x", "```", "    after a list")

        assertThat(MarkdownLines(lines).text(indented = true).map { it.first }).containsExactly(0, 6)
    }
}
