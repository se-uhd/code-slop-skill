package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.writing.Prose
import de.seuhd.codeslop.cli.writing.Quotations
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The code lines of a comment, and the quotations and code spans that the prose of a comment leaves out. */
class CommentCodeTest {
    @Test
    fun `the indentation of the text leaves out blank lines, and a deeper block after a blank line is code`() {
        assertThat(CommentCode.lines(listOf("text one", "", "more text"), listOf("    ", "", "    ")))
            .containsExactly(false, false, false)
        assertThat(
            CommentCode.lines(listOf("text", "", "code", "more code", "", "code", "Text"), indents(1, 0, 5, 5, 0, 5, 1))
        ).containsExactly(false, false, true, true, true, true, false)
        assertThat(CommentCode.lines(listOf("text", "deep text"), indents(1, 5))).containsExactly(false, false)
        assertThat(CommentCode.lines(emptyList(), emptyList())).isEmpty()
    }

    @Test
    fun `a tab and a fence make code, and a declaration continues only deeper and across blank lines`() {
        assertThat(CommentCode.lines(listOf("root -> child"), listOf("\t"))).containsExactly(true)
        assertThat(CommentCode.lines(listOf("```", "a", "```", "Text"), indents(1, 1, 1, 1)))
            .containsExactly(true, true, true, false)
        assertThat(CommentCode.lines(listOf("val x = listOf(", "a, b)", "The cache grows."), indents(1, 3, 1)))
            .containsExactly(true, true, false)
        assertThat(
            CommentCode.lines(listOf("val x = 1", "The cache grows."), indents(1, 1))
        ).containsExactly(true, false)
        assertThat(CommentCode.lines(listOf("val x = listOf(", "", "a, b)"), indents(1, 0, 3)))
            .containsExactly(true, false, true)
        assertThat(
            CommentCode.lines(listOf("fun a(", "}", "The map {"), indents(1, 1, 1))
        ).containsExactly(true, true, true)
    }

    @Test
    fun `a code span opens only at an odd backtick, and a quotation can open at the start of a line`() {
        assertThat(Prose.clean(listOf("a `b` c", "d ` e"), values = false)).containsExactly("a X c", "d ` e")
        assertThat(Prose.clean(listOf("\"a b", "c\" d"), values = false)).containsExactly("X", " d")
        assertThat(Quotations.unclosed("a \"b")).isEqualTo(2)
        assertThat(Quotations.unclosed("a \"b\" c")).isEqualTo(-1)
        assertThat(Quotations.close("b.\" Then", '"')).isEqualTo(2)
        assertThat(Quotations.close("no quote", '"')).isEqualTo(-1)
        assertThat(Quotations.end("b.\"", 2)).isEqualTo(".")
        assertThat(Quotations.end("b\"", 1)).isEmpty()
    }

    private fun indents(vararg widths: Int) = widths.map { " ".repeat(it) }
}
