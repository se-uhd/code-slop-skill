package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The words of a shell command as the push guard reads them (ADR 015): the parts between separators, the words after
 * quote removal, the targets of the output redirections, and the text of each part.
 */
class CommandTextTest {
    private fun words(
        command: String,
        lines: Boolean = false
    ): List<List<String>> = CommandText.parts(command, lines).map { it.words }

    @Test
    fun `removes the quotes of each word and keeps a quoted blank in its word`() {
        val words = words("echo a 'b c' \"d \\\"e\\\" \\x\" $'f\\'g\\n' $\"h\" i\\ j '' x#y \\")

        // code-slop: allow fragile-test the test supplies the command
        assertThat(words).containsExactly(listOf("echo", "a", "b c", "d \"e\" \\x", "f'g\\n", "h", "i j", "", "x#y"))
    }

    @Test
    fun `ends a part at a line break, a semicolon, a pipe, and an ampersand, and keeps the text of each part`() {
        val parts = CommandText.parts("  a b  ; c && d || e | f & g\nh", lines = false)

        assertThat(parts.map { it.words }).containsExactly(
            listOf("a", "b"),
            listOf("c"),
            listOf("d"),
            listOf("e"),
            listOf("f"),
            listOf("g"),
            listOf("h")
        )
        assertThat(parts.map { it.text }).containsExactly("a b", "c", "d", "e", "f", "g", "h")
    }

    @Test
    fun `takes the word after an output redirection as a target, without the number of a file descriptor`() {
        val part = CommandText.parts("x 2>err >out >|clobber &>all 2>&1 <in", lines = false).single()

        assertThat(part.words).containsExactly("x", "in")
        assertThat(part.targets).containsExactly("err", "out", "clobber", "all", "1")
        assertThat(part.text).isEqualTo("x 2>err >out >|clobber &>all 2>&1 <in")
    }

    @Test
    fun `skips a comment up to the end of its line, also one with a quote`() {
        assertThat(words("a # don't 'b\nc")).containsExactly(listOf("a"), listOf("c"))
    }

    @Test
    fun `joins the lines of a backslash before a line break`() {
        assertThat(words("a\\\nb \\\n  c")).containsExactly(listOf("ab", "c"))
    }

    @Test
    fun `reads a quote across lines, or with lines up to the end of its line`() {
        val command = "a 'b\nc' d\ne"

        assertThat(words(command)).containsExactly(listOf("a", "b\nc", "d"), listOf("e"))
        assertThat(words(command, lines = true)).containsExactly(listOf("a", "b"), listOf("c d"), listOf("e"))
    }
}
