package de.seuhd.codeslop.cli.vendor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText

/**
 * The Markdown files of the plugin, which `vendor` copies to a consumer, have no code span with a space next to its
 * backticks. The default rule MD038 of markdownlint refuses such a span in the build of a consumer, such as campus.
 */
class ShippedMarkdownTest {
    private val plugin: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop")

    @Test
    fun `no Markdown file of the plugin has a code span with a space next to its backticks`() {
        val files = Files.walk(plugin).use { paths -> paths.filter { it.toString().endsWith(".md") }.toList() }

        val spans =
            files.flatMap { file ->
                val path = plugin.relativize(file).invariantSeparatorsPathString
                CodeSpanSpaces.lines(file.readText()).map { "$path:$it" }
            }

        assertThat(files).hasSizeGreaterThan(MIN_FILES)
        assertThat(spans).isEmpty()
    }

    @Test
    fun `finds the code spans that MD038 of markdownlint reports, at the line of the space`() {
        assertThat(CodeSpanSpaces.lines(REPORTED)).containsExactly(3, 5, 7, 9, 12, 14, 17, 20, 22, 24)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "`` `backticks` `` and `` backtick` ``",
            "` code ` with a space on both sides",
            "` ` and `   ` hold only spaces",
            "a span that opens at the end of a line `\nfoo` text",
            "a span that closes after a line break `foo\n` text",
            "`foo\n   bar` and `foo\n   ` text",
            "- an item `\n  foo` text",
            "\\`no span ` here",
            "``x ` text",
            "```text\n`in a fence ` text\n```",
            "Text.\n\n    `indented code ` text",
            "<!-- `in a comment ` -->",
            "---\ntitle: `front matter `\n---\n\nText."
        ]
    )
    fun `accepts the code spans that MD038 of markdownlint accepts`(text: String) {
        assertThat(CodeSpanSpaces.lines(text)).isEmpty()
    }

    private companion object {
        const val MIN_FILES = 10

        val REPORTED =
            """
            # Spans that markdownlint 0.42.1 reports

            A `trailing ` space.

            A ` leading` space.

            `   both   ` sides.

            Two spaces `foo  ` at the end, and ``  `foo` `` with a backtick.

            A span that opens at the end of a line `
               foo` with the spaces of the next line.

            A tab `${'\t'}foo` at the start.

            - An item `foo
              bar ` that ends after a space on its second line.

            - An item `
                foo` with more spaces than the item.

            `a`b ` c` after a span.

            | A ` cell` of a table |
            """.trimIndent()
    }
}

/**
 * The lines of the code spans of a Markdown text with a space next to a backtick, as the rule MD038 of markdownlint
 * 0.42.1 reports them. It reads the text outside the front matter, code blocks, and HTML comments, after the
 * indentation of a list item, and it drops the padding of one space on both sides that CommonMark removes. A line
 * ending inside a span separates its data, so a space only next to a line ending passes.
 */
object CodeSpanSpaces {
    private val START = Regex("""^(\s+)(\S)""")
    private val END = Regex("""(\S)(\s+)$""")
    private val DATA = Regex("[^\n]+")
    private val PADDING = setOf(' ', '\n')

    /** The line, counted from 1, of each space next to the backticks of a code span in [text]. */
    fun lines(text: String): List<Int> =
        Blocks(text.lines())
            .blocks
            .flatMap(::spans)
            .distinct()

    private class Line(
        val number: Int,
        val text: String
    )

    private class Blocks(
        lines: List<String>
    ) {
        val blocks = mutableListOf<MutableList<Line>>()
        private val front =
            if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0
        private var fenced = false
        private var indented = false
        private var comment = false
        private var indent = 0
        private var blank = true
        private var open = false

        init {
            lines.forEachIndexed(::read)
        }

        private fun read(
            index: Int,
            line: String
        ) {
            val item = ITEM.matchEntire(line)?.groups?.get(CONTENT)
            if (prose(index, line, item != null)) add(index, line, item) else open = false
            if (comment && "-->" in line) comment = false
            blank = line.isBlank()
        }

        private fun prose(
            index: Int,
            line: String,
            item: Boolean
        ): Boolean {
            val text = line.isNotBlank() && !item
            if (text && blank && leading(line) < indent) indent = 0
            return !code(line, text) && index >= front && line.isNotBlank()
        }

        private fun code(
            line: String,
            text: Boolean
        ): Boolean {
            val fence = FENCE.containsMatchIn(line)
            if (fence) fenced = !fenced
            indented = text && leading(line) >= indent + CODE_INDENT && (indented || !open)
            comment = comment || line.trimStart().startsWith("<!--")
            return fence || fenced || indented || comment
        }

        private fun add(
            index: Int,
            line: String,
            item: MatchGroup?
        ) {
            if (item != null) indent = item.range.first
            val alone = line.trimStart().first() in "#|"
            if (!open || item != null || alone) blocks += mutableListOf<Line>()
            blocks.last() += Line(index + 1, item?.value ?: line.drop(minOf(indent, leading(line))))
            open = !alone
        }

        private fun leading(line: String): Int = line.length - line.trimStart().length

        private companion object {
            val ITEM = Regex("""^ *(?:[-*+]|\d{1,9}[.)]) {1,4}(?<content>.*)$""")
            val FENCE = Regex("""^ {0,3}(?:```|~~~)""")
            const val CONTENT = "content"
            const val CODE_INDENT = 4
        }
    }

    private fun spans(block: List<Line>): List<Int> {
        val text = block.joinToString("\n") { it.text }
        val starts = block.runningFold(0) { offset, line -> offset + line.text.length + 1 }
        val line = { offset: Int -> block[starts.indexOfLast { it <= offset }].number }
        val found = mutableListOf<Int>()
        var index = 0
        while (index < text.length) {
            val run = run(text, index)
            val close = if (run > 0) closing(text, index + run, run) else -1
            if (close >= 0) found += spaces(text, index + run, close).map(line)
            index +=
                when {
                    text[index] == '\\' -> 2
                    run == 0 -> 1
                    close < 0 -> run
                    else -> close + run - index
                }
        }
        return found
    }

    private fun run(
        text: String,
        index: Int
    ): Int {
        var end = index
        while (end < text.length && text[end] == '`') end++
        return end - index
    }

    private fun closing(
        text: String,
        from: Int,
        length: Int
    ): Int {
        var index = text.indexOf('`', from)
        while (index >= 0 && run(text, index) != length) index = text.indexOf('`', index + run(text, index))
        return index
    }

    private fun spaces(
        text: String,
        start: Int,
        end: Int
    ): List<Int> {
        val content = text.substring(start, end)
        val padded =
            content.length > 1 && content.first() in PADDING && content.last() in PADDING &&
                content.any { it !in PADDING }
        val first = if (padded) start + 1 else start
        val data = DATA.findAll(text.substring(first, if (padded) end - 1 else end)).toList()
        val head = data.firstOrNull()?.takeIf { piece -> extra(START.find(piece.value), 1, 2, padded) > 0 }
        val tail = data.lastOrNull()?.takeIf { piece -> extra(END.find(piece.value), 2, 1, padded) > 0 }
        return listOfNotNull(head?.let { first + it.range.first }, tail?.let { first + it.range.last })
    }

    private fun extra(
        match: MatchResult?,
        spaces: Int,
        next: Int,
        padded: Boolean
    ): Int {
        val groups = match?.groupValues ?: return 0
        return groups[spaces].length - if (groups[next] == "`" && !padded) 1 else 0
    }
}
