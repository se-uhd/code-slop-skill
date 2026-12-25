package de.seuhd.codeslop.cli.util

import org.commonmark.node.Code
import org.commonmark.node.Heading
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.InlineParser
import org.commonmark.parser.Parser

/** The nodes of a Markdown text, as commonmark-java parses it, each with its lines and columns (ADR 030, ADR 031). */
object CommonMark {
    private val PARSER = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
    private val BLOCK_PARSER =
        Parser
            .builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .inlineParserFactory {
                InlineParser { text, node -> if (node is Heading) node.appendChild(Text(text.content)) }
            }.build()

    /** The document that holds the blocks of [markdown]. */
    fun parse(markdown: String): Node = PARSER.parse(markdown)

    /**
     * The document that holds the blocks of [markdown], each heading with its source as one [Text]. The nodes of the
     * text of the other blocks are left out, because they need more memory.
     */
    fun blocks(markdown: String): Node = BLOCK_PARSER.parse(markdown)

    /** The nodes directly below [node], in their order. */
    fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()

    /** The text of [paragraph] without its markup by the index of the line, with each code span in backticks. */
    fun lines(paragraph: Node): Map<Int, String> =
        descendants(paragraph)
            .filter { it is Text || it is Code }
            .groupBy({ it.sourceSpans.first().lineIndex }) {
                if (it is Code) "`${it.literal}`" else (it as Text).literal
            }.mapValues { it.value.joinToString("") }

    /** The nodes at any depth below [root], each before the nodes below it. */
    fun descendants(root: Node): Sequence<Node> =
        generateSequence(root.firstChild) { node ->
            node.firstChild
                ?: generateSequence(node) { it.parent }.takeWhile { it !== root }.firstNotNullOfOrNull { it.next }
        }
}
