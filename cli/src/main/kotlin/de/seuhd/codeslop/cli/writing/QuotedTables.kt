package de.seuhd.codeslop.cli.writing

/**
 * The tables of a Markdown file that name the words of their first column instead of using them. A table of vocabulary
 * to avoid is one by its first header. A table whose first column holds only labels of at most [MAX_LABEL_WORDS] words
 * is one too. It lists the words that a style guide restricts, or the symbols that a program shows.
 */
object QuotedTables {
    /** The lines, counted from 1, of the headers of the tables among the numbered lines of [text] that quote. */
    fun headers(text: List<Pair<Int, String>>): Set<Int> {
        val tables = mutableListOf<MutableList<Pair<Int, String>>>()
        var open = false
        for ((index, line) in text) {
            val trimmed = line.trim()
            if (trimmed.startsWith("|") && !open) tables += mutableListOf<Pair<Int, String>>()
            if (trimmed.startsWith("|")) tables.last() += index to trimmed
            open = trimmed.startsWith("|")
        }
        return tables
            .filter { rows ->
                val body = rows.drop(1).filterNot { Sources.TABLE_SEPARATOR.matches(it.second) }
                Sources.AVOID_HEADER.containsMatchIn(rows.first().second) ||
                    (body.isNotEmpty() && body.all { label(it.second) })
            }.map { it.first().first + 1 }
            .toSet()
    }

    private fun label(row: String): Boolean =
        Prose
            .clean(
                Sources.FIRST_CELL
                    .find(row)
                    ?.value
                    .orEmpty()
                    .trim('|')
            ).split(' ')
            .filter { it.any(Char::isLetterOrDigit) }
            .size <= MAX_LABEL_WORDS

    private const val MAX_LABEL_WORDS = 4
}
