package de.seuhd.codeslop.cli.support

/** The rows of the tables of a Markdown text. */
object MarkdownTable {
    /** The cells of each row of [text] with [first] as its first cell, such as a rule ID. */
    fun rows(
        text: String,
        first: String
    ): List<List<String>> =
        text
            .lines()
            .filter { it.startsWith("| ") && it.endsWith(" |") }
            .map { it.removeSurrounding("| ", " |").split(" | ") }
            .filter { it.first() == first }
}
