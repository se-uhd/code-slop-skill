package de.seuhd.codeslop.cli.util

import org.commonmark.node.Node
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
            .inlineParserFactory { InlineParser { _, _ -> } }
            .build()

    /** The document that holds the blocks of [markdown]. */
    fun parse(markdown: String): Node = PARSER.parse(markdown)

    /** The document that holds the blocks of [markdown] without the nodes of their text, which need more memory. */
    fun blocks(markdown: String): Node = BLOCK_PARSER.parse(markdown)

    /** The nodes directly below [node], in their order. */
    fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()

    /** The nodes at any depth below [root], each before the nodes below it. */
    fun descendants(root: Node): Sequence<Node> =
        generateSequence(root.firstChild) { node ->
            node.firstChild
                ?: generateSequence(node) { it.parent }.takeWhile { it !== root }.firstNotNullOfOrNull { it.next }
        }
}
