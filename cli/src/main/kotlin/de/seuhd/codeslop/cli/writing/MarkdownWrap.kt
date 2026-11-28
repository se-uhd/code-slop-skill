package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.markdownWords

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

private val BLOCK_START = Regex("""[-*+>|#]+|\d+[.)]""")
