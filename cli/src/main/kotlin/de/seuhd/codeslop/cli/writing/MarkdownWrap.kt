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

internal fun wrapLongParagraphs(
    text: String,
    width: Int = WIDTH
): String {
    val lines = text.split('\n')
    if (lines.none { it.length > width }) return text
    val out = mutableListOf<String>()
    val paragraph = mutableListOf<String>()

    fun flush() {
        out += if (paragraph.any { it.length > width }) wrapParagraph(paragraph, width) else paragraph
        paragraph.clear()
    }
    var frontMatter = lines.first() == FRONT_MATTER
    var fence: String? = null
    for ((index, line) in lines.withIndex()) {
        val opening = FENCE.find(line)?.groupValues?.get(1)
        when {
            frontMatter -> {
                frontMatter = index == 0 || line != FRONT_MATTER
            }

            fence != null -> {
                if (line.trimStart().startsWith(fence)) fence = null
            }

            opening != null -> {
                fence = opening
            }

            line.isNotBlank() && VERBATIM.find(line) == null -> {
                if (ITEM.find(line.trimStart()) != null) flush()
                paragraph += line
                continue
            }
        }
        flush()
        out += line
    }
    flush()
    return out.joinToString("\n")
}

private fun wrapParagraph(
    lines: List<String>,
    width: Int
): List<String> {
    val first = lines.first()
    val lead = first.takeWhile { it == ' ' }
    val marker = ITEM.find(first.drop(lead.length))?.value.orEmpty()
    val joined = (listOf(first.trimEnd()) + lines.drop(1).map { it.trim() }).joinToString(" ")
    return wrapMarkdown(joined, width, lead + " ".repeat(marker.length))
}

private const val WIDTH = 120
private const val FRONT_MATTER = "---"

private val BLOCK_START = Regex("""[-*+>|#]+|\d+[.)]""")
private val ITEM = Regex("""^(?:[-*+]|\d+[.)]) """)
private val FENCE = Regex("""^\s*(```|~~~)""")
private val VERBATIM = Regex("""^\s*(?:#|\||>|<!--)""")
