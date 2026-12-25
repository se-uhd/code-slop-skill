package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.util.CommonMark
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text

/** The lines of a Markdown file, split into front matter, fenced code blocks, tables, and prose. */
class MarkdownLines(
    private val lines: List<String>
) {
    private val frontMatterEnd =
        if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0
    private val markdown = (List(frontMatterEnd) { "" } + lines.drop(frontMatterEnd)).joinToString("\n")
    private val code =
        CommonMark
            .descendants(CommonMark.blocks(markdown))
            .filterIsInstance<FencedCodeBlock>()
            .flatMap { it.sourceSpans }
            .map { it.lineIndex }
            .toSet()

    /** Returns the index and the text of each line outside the front matter, code blocks, tables, and link targets. */
    fun prose(): List<Pair<Int, String>> =
        text().filter { [_, line] -> !line.trimStart().startsWith("|") && !LINK_TARGET.matches(line) }

    /** Returns the index and text of each line outside the front matter and the fenced code blocks, tables included. */
    fun text(): List<Pair<Int, String>> =
        lines
            .withIndex()
            .drop(frontMatterEnd)
            .filter { it.index !in code }
            .map { it.index to it.value }

    /** Returns the text of each heading without its markup, such as `Use of git` for `## Use of [git](a.md)`. */
    fun headings(): List<String> =
        CommonMark
            .descendants(CommonMark.parse(markdown))
            .filterIsInstance<Heading>()
            .map { heading -> CommonMark.descendants(heading).joinToString("", transform = ::plain) }
            .toList()

    private fun plain(node: Node): String =
        when (node) {
            is Text -> node.literal
            is Code -> node.literal
            is SoftLineBreak -> " "
            else -> ""
        }

    companion object {
        val LINK_TARGET = Regex("""^\[[^]]+]: \S+$""")

        /** Splits [text] into lines as `File.readLines` of Kotlin does, which the Gradle tasks used. */
        fun split(text: String): List<String> = text.lines().let { if (it.last().isEmpty()) it.dropLast(1) else it }
    }
}
