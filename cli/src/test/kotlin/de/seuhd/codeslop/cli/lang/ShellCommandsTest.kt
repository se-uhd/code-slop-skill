package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ShellCommandsTest {
    private fun file(text: String) = SourceFile("x.sh", Languages.byId("shell")!!, text)

    private fun words(
        text: String,
        line: Int = 1
    ): List<List<String>> = ShellCommands(file(text)).commands(line).map { it.words }

    @Test
    fun `keeps the quotes and escapes of each word and the brackets of a condition and a substitution`() {
        val words = words("[[ -n \"\$a\" ]] && echo \"x \\\" y\" 'z\\' \$(date +%s) | cat # done\n")

        assertThat(words).containsExactly(
            listOf("[[", "-n", "\"\$a\"", "]]"),
            listOf("echo", "\"x \\\" y\"", "'z\\'", "\$(date", "+%s)"),
            listOf("cat")
        )
    }

    @Test
    fun `leaves out a comment of any length, also a bare hash`() {
        val text = "run a # note\nrun b #\n"

        assertThat(listOf(1, 2).map { words(text, it) })
            .containsExactly(listOf(listOf("run", "a")), listOf(listOf("run", "b")))
    }

    @Test
    fun `keeps a backslash at the end of a line in an open double quote`() {
        assertThat(words("echo \"a \\\nb\"\n")).containsExactly(listOf("echo", "\"a \\"))
    }

    @Test
    fun `gives the offsets of each command in the file`() {
        val file = file("echo a | grep -q b\n  run x; done\n")
        val commands = ShellCommands(file)

        val texts = listOf(1, 2).flatMap { commands.commands(it) }.map { file.text.substring(it.offset, it.end) }

        assertThat(texts).containsExactly("echo a", "grep -q b", "run x", "done")
    }
}
