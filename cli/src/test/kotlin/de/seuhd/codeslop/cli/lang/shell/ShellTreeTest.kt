package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** The syntax tree of a shell file from shfmt: its statements, commands, words, functions, and Bats tests. */
class ShellTreeTest {
    @TempDir
    lateinit var work: Path

    private fun tree(
        text: String,
        path: String = "tests/x.bats"
    ): ShellTree = SourceFile(path, ShellLanguage(), text).shellTree

    private fun ShellTree.namesWhere(place: (ShellStatement) -> Boolean): List<String?> =
        commands.filter { place(it.statement) }.map { it.name }

    @Test
    fun `reads no tree without shfmt or from a text that shfmt cannot parse, and says why`() {
        val file = SourceFile("tests/x.bats", ShellLanguage(), "run a\n")
        val missing = ShellTree.of(file, "shfmt-that-is-missing")
        val broken = tree("echo \"open\n")
        val shfmt = Files.writeString(work.resolve("shfmt"), "#!/bin/sh\necho '{'\n")
        shfmt.toFile().setExecutable(true)
        val unreadable = ShellTree.of(file, shfmt.toString())

        assertThat(missing.failure).contains("shfmt-that-is-missing", Shfmt.VERSION)
        assertThat(missing.commands).isEmpty()
        assertThat(unreadable.failure).isNotNull()
        assertThat(broken.failure).contains("tests/x.bats:1:6")
        assertThat(broken.statements).isEmpty()
        assertThat(tree("run a\n").failure).isNull()
        assertThat(listOf(missing, unreadable, broken, tree("run a\n")).map { it.cause })
            .containsExactly(Shfmt.Cause.MISSING, Shfmt.Cause.FAILED, Shfmt.Cause.UNPARSED, null)
    }

    @Test
    fun `takes only a message with a position for an error in the text, also with a number too large for shfmt`() {
        val shfmt = work.resolve("shfmt")
        Files.writeString(shfmt, "#!/bin/sh\necho 'read /dev/stdin: input/output error' >&2\nexit 1\n")
        shfmt.toFile().setExecutable(true)

        val column = Shfmt.read("x.sh", "echo ${"x".repeat(20_000)} (\n")
        val line = Shfmt.read("x.sh", "\n".repeat(300_000) + "echo (\n")
        val input = Shfmt.read("x.sh", "echo\n", shfmt.toString())

        assertThat(listOf(column, line, input).map { it.cause })
            .containsExactly(Shfmt.Cause.UNPARSED, Shfmt.Cause.UNPARSED, Shfmt.Cause.FAILED)
        assertThat(listOf(column, line).map { it.failure.orEmpty().substringBefore(": ") })
            .containsExactly("x.sh:1:?", "x.sh:?:1")
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `stops a shfmt that does not finish, and reads a failed temporary folder as a failure`() {
        val shfmt = work.resolve("shfmt")
        Files.writeString(shfmt, "#!/bin/sh\nexec sleep 30\n")
        shfmt.toFile().setExecutable(true)
        val file = Files.writeString(work.resolve("file"), "")
        val before = ProcessHandle.current().children().toList()

        val hung = Shfmt.read("x.sh", "echo\n", shfmt.toString(), seconds = 1)
        val after = ProcessHandle.current().children().toList()
        val folder = Shfmt.read("x.sh", "echo\n", temporary = file)

        assertThat(after).isSubsetOf(before)
        assertThat(hung.json).isNull()
        assertThat(valuesIn(hung.failure.orEmpty(), "1")).containsExactly("1")
        assertThat(folder.json).isNull()
        assertThat(folder.failure).doesNotContain(Shfmt.EXECUTABLE + " is")
        assertThat(listOf(hung, folder).map { it.cause }).containsOnly(Shfmt.Cause.FAILED)
    }

    @Test
    fun `finds the commands between two places of a long file without a search through all commands`() {
        val long = tree("run a\n".repeat(10_000))
        val places = listOf(long.commands.first().start, long.commands.last().start)

        val [found, work] =
            withCpuTime { (1..100_000).flatMap { places.map { long.commands(it, it + 1).size } } }

        assertThat(found).containsOnly(1)
        assertThat(work).isLessThan(Duration.ofSeconds(1))
    }

    @Test
    fun `takes the dialect from the extension or from the program that the shebang runs`() {
        assertThat(Shfmt.dialect("x.zsh", "echo\n")).isEqualTo("zsh")
        assertThat(Shfmt.dialect("tests/t", "#!/opt/bats-core/bin/bash\n")).isEqualTo("bash")
        assertThat(Shfmt.dialect("tests/t", "#!/usr/bin/env -S bats --tap\n")).isEqualTo("bats")
        assertThat(Shfmt.dialect("tests/t", "#!/bin/zsh -f\n")).isEqualTo("zsh")
        assertThat(Shfmt.dialect("tests/t.bats", "echo\n")).isEqualTo("bats")
        assertThat(Shfmt.dialect("x.sh", "# bats and zsh\n")).isEqualTo("bash")
    }

    @Test
    fun `reads a variable in arithmetic once, and a variable of a redirection of the command`() {
        val commands = tree($$"echo $(( ${x} + y ))\ngrep -q a <<<\"$output\"\n", "x.sh").commands

        assertThat(commands.map { command -> command.parameters.map { it.name } })
            .containsExactly(listOf("x", "y"), listOf("output"))
    }

    @Test
    fun `decodes the escapes of an ANSI-C string, and gives no value for an escape of a code point`() {
        assertThat(shellWord("$'a\\tb\\'c'").value).isEqualTo("a\tb'c")
        assertThat(shellWord("$'\\x41'").value).isNull()
        assertThat(shellWord("'a\\tb'").value).isEqualTo("a\\tb")
    }

    @Test
    fun `names the version of shfmt that mise_toml pins`() {
        val mise = Files.readString(Path.of(System.getProperty("user.dir")).parent.resolve("mise.toml"))

        assertThat(mise.lines()).contains("shfmt = '${Shfmt.VERSION}'")
    }

    @Test
    fun `gives offsets in the text, also after characters that UTF-8 encodes in several bytes`() {
        val text = "# Grüße 🙂\necho ok\n"
        val command = tree(text, "x.sh").commands.single()

        assertThat(text.substring(command.start, command.end)).isEqualTo("echo ok")
    }

    @Test
    fun `reads the words of a command with their literal values, globs, and texts without quotes`() {
        val words = tree($$"cp \"$DIR\"/a.sh 'b c' \"d\\$e\" $(f) x\\ y\n", "x.sh").commands.first().words

        assertThat(words.map { it.value }).containsExactly("cp", null, "b c", $$"d$e", null, "x y")
        assertThat(words.map { it.glob }).containsExactly("cp", "*/a.sh", "b c", $$"d$e", "*", "x y")
        assertThat(words[1].unquoted).isEqualTo($$"$DIR/a.sh")
        assertThat(words[1].leading).isEqualTo($$"$DIR")
        assertThat(words[1].rest).isEqualTo("/a.sh")
    }

    @Test
    fun `reads a test and an arithmetic command as words with their brackets and operators`() {
        val commands = tree($$"[[ ! $output != *\"x\"* ]]\n(( n < 3 ))\nlocal v=$(f) w\n", "x.sh").commands

        assertThat(commands.map { it.name }).containsExactly("[[", "((", "local", "f")
        assertThat(commands[0].words.map { it.value }).containsExactly("[[", "!", null, "!=", "*x*", "]]")
        assertThat(commands[1].parameters.map { it.name to it.arithmetic }).containsExactly("n" to true)
        assertThat(commands[2].assigned).containsExactly("v")
    }

    @Test
    fun `reads where a statement runs, in a body, at its end, in a condition, a substitution, or the background`() {
        val text =
            "@test \"t\" {\n  if grep -q a f; then b; fi\n  ( sleep 1; c ) &\n  x=$(date)\n  d && e\n}\nf() { g; }\n"
        val tree = tree(text)
        val function = tree.functions.single()
        val substitution = tree.substitutions.single().first

        assertThat(tree.tests.map { it.name }).containsExactly("t")
        assertThat(function.name).isEqualTo("f")
        assertThat(tree.namesWhere { it.condition }).containsExactly("grep")
        assertThat(tree.namesWhere { it.background }).containsExactly("sleep", "c")
        assertThat(tree.namesWhere { it.substitution != null }).containsExactly("date")
        assertThat(tree.namesWhere { it.substitution === substitution }).containsExactly("date")
        assertThat(tree.namesWhere { it.last }).containsExactly("e", "g")
        assertThat(tree.namesWhere { it.owner === function.declaration }).containsExactly("g")
        assertThat(tree.substitutions.map { it.second?.name }).containsExactly("date")
    }

    @Test
    fun `reads the operands of a list and the statements whose failure becomes its status`() {
        val list = tree("a && b || c\n", "x.sh").top.single()

        assertThat(list.end - list.start).isEqualTo("a && b || c".length)
        assertThat(list.operator).isEqualTo(ShellStatement.OR)
        assertThat(list.first.command?.name).isEqualTo("a")
        assertThat(list.final.command?.name).isEqualTo("c")
        assertThat(list.left?.exposed?.map { it.command?.name }).containsExactly("a", "b")
        assertThat(list.exposed.map { it.command?.name }).containsExactly("c")
    }

    @Test
    fun `reads a function whose line ends with a comment @test as a test, and the dialect by extension or shebang`() {
        val marked = tree("check() { # @test\n  run a\n}\n")
        val script = tree("#!/usr/bin/env bats\n@test \"t\" { :; }\n", "tests/t")
        val bash = tree("@test \"t\" { :; }\n", "tests/t.sh")

        assertThat(marked.tests.map { it.name }).containsExactly("check")
        assertThat(script.tests.map { it.name }).containsExactly("t")
        assertThat(bash.failure).contains("tests/t.sh:1:16:")
    }
}
