package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/** The simple commands of a shell line with the files that they read, each in the directory where it runs. */
class ShellLineTest {
    private val root = Path.of("/repo")
    private val texts =
        mapOf("/repo/sub/script" to "gh pr view\n", "/repo/script" to "ls\n", "/repo/sub/setup.sh" to "export X=1\n")

    private fun commands(line: String): List<ShellLine.Command> =
        ShellLine(line, ShellFiles({ texts[it] }, start = root)).commands()

    @Test
    fun `reads the file of an input redirection in the directory of the command, after cd sub`() {
        assertThat(commands("cd sub && sh < script")[1].stdin).isEqualTo(texts["/repo/sub/script"])
    }

    @Test
    fun `keeps the directory after a sourced file, since the tracker does not follow a cd in it`() {
        assertThat(commands("cd sub && . ./setup.sh && touch a").last().place()).isEqualTo(root.resolve("sub"))
    }

    @Test
    fun `keeps a dollar before a quote in the body of a heredoc as written and reads a command substitution there`() {
        val found = commands("cat <<EOF\n$'a' $\"b\" $(touch f)\nEOF")

        assertThat(found.map { it.words }).contains(listOf("touch", "f"))
        assertThat(found.first { it.name == "cat" }.stdin).startsWith("$'a' $\"b\" ")
    }

    @Test
    fun `decodes the simple escapes of an ANSI-C quote and reads any other escape as an expansion`() {
        val words = commands("echo $'a\\tb' $'\\x2egit/code-slop' $'.git\\0'").single().words

        assertThat(words).containsExactly("echo", "a\tb", "${ShellLine.MARK}2egit/code-slop", ".git${ShellLine.MARK}")
    }
}
