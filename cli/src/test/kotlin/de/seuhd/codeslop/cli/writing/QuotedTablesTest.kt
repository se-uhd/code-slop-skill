package de.seuhd.codeslop.cli.writing

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The tables in which [QuotedTables] reads the first column as names: by the header, and by labels of at most four
 * words.
 */
class QuotedTablesTest {
    private fun headers(vararg lines: String) = QuotedTables.headers(lines.withIndex().map { it.index to it.value })

    @Test
    fun `a first column of labels of at most four words quotes, and a longer cell or no body does not`() {
        assertThat(headers("| A | B |", "|---|---|", "| one two three four | x |", "| `a b c d e` | y |"))
            .containsExactly(1)
        assertThat(headers("| A | B |", "|---|---|", "| one two three four five | x |")).isEmpty()
        assertThat(headers("| A | B |", "|---|---|")).isEmpty()
    }

    @Test
    fun `the header of vocabulary to avoid quotes any cell, and a line of text ends a table`() {
        val lines =
            arrayOf(
                "| Avoid | Use |",
                "|---|---|",
                "| one two three four five six | x |",
                "text",
                "| C | D |",
                "|---|---|",
                "| one two three four five | y |",
                "",
                "  | E | F |",
                "|---|---|",
                "| e | f |"
            )

        assertThat(headers(*lines)).containsExactly(1, 9)
    }
}
