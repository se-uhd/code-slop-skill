package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.ExemptionComment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Exemption comments in the HTML comments of a Markdown file, including comments that span several lines. */
class MarkdownExemptionsTest {
    private val rule = "no-avoided-words-in-markdown"
    private val comment = ExemptionComment(emptyList(), setOf(rule))

    private fun exemptions(text: String) = MarkdownExemptions(MarkdownLines.split(text), comment)

    private fun covered(text: String): List<Int> {
        val exemptions = exemptions(text)
        return MarkdownLines.split(text).indices.filter { exemptions.covers(rule, it) }
    }

    @Test
    fun `an HTML comment of its own over two lines covers the lines up to the next blank line`() {
        val text =
            "<!-- code-slop: allow no-avoided-words-in-markdown the table\nquotes a record -->\na gate\n\na gate\n"

        assertThat(covered(text)).containsExactly(0, 1, 2)
        assertThat(exemptions(text).invalid).isEmpty()
    }

    @Test
    fun `a reason starts on the second line of an HTML comment and stops at its end`() {
        val wrapped = "<!--\ncode-slop: allow no-avoided-words-in-markdown\nthe table quotes a record\n-->\na gate\n"
        val ended = "<!-- code-slop: allow no-avoided-words-in-markdown -->\nthe table quotes a record\n"

        assertThat(covered(wrapped)).containsExactly(1, 2, 3, 4)
        assertThat(exemptions(ended).invalid.map { it.first }).containsExactly(0)
    }

    @Test
    fun `an HTML comment after text covers the lines of its exemption comment, which has only its first line`() {
        val inline = "a gate <!-- code-slop: allow no-avoided-words-in-markdown the\nline quotes a tool -->\na gate\n"
        val longer = "a gate <!-- code-slop: allow no-avoided-words-in-markdown the line quotes\na tool -->\na gate\n"

        assertThat(exemptions(inline).invalid.map { it.first }).containsExactly(0)
        assertThat(covered(longer)).containsExactly(0)
    }

    @Test
    fun `allow-file over two lines exempts the file and names its rule`() {
        val text = "<!-- code-slop: allow-file no-avoided-words-in-markdown the record\nkeeps its words -->\n\na gate\n"

        assertThat(covered(text)).containsExactly(0, 1, 2, 3)
        assertThat(exemptions(text).fileRules).containsExactly(rule)
    }

    @Test
    fun `a comment in a code span opens nothing, and a comment that a code block interrupts exempts nothing`() {
        val span = "`<!--` code-slop: allow no-avoided-words-in-markdown the form\nis shown\n"
        val block =
            "<!-- code-slop: allow no-avoided-words-in-markdown the record\n```\n-->\n```\nkeeps it -->\na gate\n"

        assertThat(covered(span)).isEmpty()
        assertThat(covered(block)).isEmpty()
    }

    @Test
    fun `a comment of its own below other lines continues from its first line to the reason on its second`() {
        val text =
            "a gate\n\n<!-- code-slop: allow no-avoided-words-in-markdown\nthe table quotes a record -->\na gate\n"

        assertThat(covered(text)).containsExactly(2, 3, 4)
        assertThat(exemptions(text).invalid).isEmpty()
    }

    @Test
    fun `an exemption comment on a later line of a comment after text covers its own lines`() {
        val text =
            "a gate <!-- one\ncode-slop: allow no-avoided-words-in-markdown the line\nquotes a tool -->\na gate\n"

        assertThat(covered(text)).containsExactly(1, 2)
    }

    @Test
    fun `a comment ends at its first closing mark, and an opening mark inside it does not open a comment`() {
        val closing = "<!-- one\n<!-->\ncode-slop: allow no-avoided-words-in-markdown the table quotes -->\na gate\n"
        val inside = "<!-- a <!-->\ncode-slop: allow no-avoided-words-in-markdown the table quotes -->\na gate\n"

        assertThat(covered(closing)).isEmpty()
        assertThat(covered(inside)).isEmpty()
    }
}
