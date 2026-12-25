package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.util.CommonMark
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text

/** The lines of a Markdown file, split into front matter, code blocks, tables, and prose. */
class MarkdownLines(
    private val lines: List<String>
) {
    private val frontMatterEnd =
        if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0
    private val markdown = (List(frontMatterEnd) { "" } + lines.drop(frontMatterEnd)).joinToString("\n")
    private val blocks = CommonMark.blocks(markdown)
    private val code =
        CommonMark
            .descendants(blocks)
            .filter { it is FencedCodeBlock || it is IndentedCodeBlock }
            .flatMap(::linesOf)
            .toSet()
    private val titles = CommonMark.children(blocks).filterIsInstance<Heading>().associateBy { linesOf(it).first }

    /** The indices of the lines of each fenced code block and each comment that a line closes. */
    val quoted: Set<Int> =
        CommonMark
            .descendants(blocks)
            .filter {
                (it as? FencedCodeBlock)?.closingFenceLength != null || (it is HtmlBlock && COMMENT.matches(it.literal))
            }.flatMap(::linesOf)
            .toSet()

    /** The indices of the lines of each heading outside lists and quotes after its first line. */
    val underlines: Set<Int> = titles.values.flatMap { linesOf(it).drop(1) }.toSet()

    /** Returns the index and the text of each line outside the front matter, code blocks, tables, and link targets. */
    fun prose(): List<Pair<Int, String>> =
        text().filter { [_, line] -> !line.trimStart().startsWith("|") && !LINK_TARGET.matches(line) }

    /**
     * Returns the index and text of each line outside the front matter and code blocks, tables included. A heading
     * outside lists and quotes has the form `## Title`, and a `\` stands before each other line that starts with `#`.
     */
    fun text(): List<Pair<Int, String>> =
        lines
            .withIndex()
            .drop(frontMatterEnd)
            .filter { it.index !in code && it.index !in underlines }
            .map { [index, line] -> index to (titles[index]?.let(::title) ?: escaped(line)) }

    /** Returns the text of each heading without its markup, such as `Use of git` for `## Use of [git](a.md)`. */
    fun headings(): List<String> =
        CommonMark
            .descendants(CommonMark.parse(markdown))
            .filterIsInstance<Heading>()
            .map { heading ->
                val nodes = CommonMark.descendants(heading).toList()
                val alternatives = nodes.filterIsInstance<Image>().flatMap(CommonMark::descendants).toSet()
                nodes.filterNot { it in alternatives }.joinToString("", transform = ::plain)
            }.toList()

    private fun linesOf(block: Node): IntRange = block.sourceSpans.first().lineIndex..block.sourceSpans.last().lineIndex

    private fun title(heading: Heading): String =
        "#".repeat(heading.level) + " " + (heading.firstChild as Text).literal.replace("\n", " ")

    private fun escaped(line: String): String = if (line.trimStart().startsWith("#")) "\\$line" else line

    private fun plain(node: Node): String =
        when (node) {
            is Text -> node.literal
            is Code -> node.literal
            is SoftLineBreak -> " "
            else -> ""
        }

    companion object {
        private val COMMENT = Regex("""\s*<!--.*-->.*""", RegexOption.DOT_MATCHES_ALL)
        val LINK_TARGET = Regex("""^\[[^]]+]: \S+$""")

        /** Splits [text] into lines as `File.readLines` of Kotlin does, which the Gradle tasks used. */
        fun split(text: String): List<String> = text.lines().let { if (it.last().isEmpty()) it.dropLast(1) else it }
    }
}
