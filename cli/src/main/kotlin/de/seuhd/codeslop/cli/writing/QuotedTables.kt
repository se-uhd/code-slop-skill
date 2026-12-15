package de.seuhd.codeslop.cli.writing

/**
 * Finds the tables in a Markdown file that quote the words in their first column instead of using them. Such a table
 * starts with a header for vocabulary to avoid ([Sources.AVOID_HEADER]), or its first column holds only labels of at
 * most [MAX_LABEL_WORDS] words. Such a column lists the words that a style guide restricts, or the symbols that a
 * program shows.
 */
object QuotedTables {
    /** The line numbers, counted from 1, of the header rows of the quoting tables in the numbered lines of [text]. */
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
