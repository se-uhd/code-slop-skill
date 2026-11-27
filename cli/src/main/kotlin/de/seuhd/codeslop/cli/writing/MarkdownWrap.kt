package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.markdownWords

/**
 * Wraps a line of Markdown prose at [width] characters, with [indent] before each continuation line. A continuation
 * line never starts with a word that Markdown reads as the start of a block, such as `-` or `1.`, so the wrapped text
 * renders as the line did.
 */
internal fun wrapMarkdown(
    line: String,
    width: Int = WIDTH,
    indent: String = ""
): List<String> {
    val lead = line.takeWhile { it == ' ' }
    val lines = mutableListOf(mutableListOf<String>())

    fun length(index: Int): Int =
        (if (index == 0) lead.length else indent.length) + lines[index].sumOf { it.length + 1 } - 1
    for (word in markdownWords(line)) {
        val current = lines.last()
        if (current.isNotEmpty() && length(lines.lastIndex) + 1 + word.length > width) {
            val next = mutableListOf<String>()
            if (BLOCK_START.matches(word) && current.size > 1) next += current.removeAt(current.lastIndex)
            lines += next
        }
        lines.last() += word
    }
    return lines.mapIndexed { index, words -> (if (index == 0) lead else indent) + words.joinToString(" ") }
}

private const val WIDTH = 120

/** A word that starts a block of Markdown at the start of a line: a list marker, a heading, a quote, or a table. */
private val BLOCK_START = Regex("""[-*+>|#]+|\d+[.)]""")
