package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** The simple commands that a shell line runs, without its reserved words and wrappers, which the posts read. */
class ShellCommandsTest {
    private val files = mapOf("items.txt" to "1\n2\n", "notes.md" to "Notes.\n")

    private fun resolve(line: String): ShellCommands.Result = ShellCommands.of(line) { files[it] }

    private fun words(line: String): List<List<String>> = resolve(line).commands.map { it.words }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "time -o out.txt -p gh pr view",
            "nice -n 5 gh pr view",
            "nice --adjustment=5 gh pr view",
            "stdbuf -o L -e0 gh pr view",
            "exec -a name gh pr view",
            "timeout --signal=KILL -k 5 10 gh pr view",
            "env -i -u A -C dir B=1 gh pr view",
            "command -p gh pr view",
            "builtin gh pr view",
            "noglob gh pr view",
            "coproc gh pr view",
            "env -- gh pr view",
            "if ! { gh pr view; }; then :; fi",
            "until gh pr view; do :; done"
        ]
    )
    fun `removes the reserved words and the wrappers before the command`(line: String) {
        assertThat(words(line)).contains(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["command -v gh", "command -V gh", "for f in a b; do :; done", "select x in a; do :; done"])
    fun `runs no command for a query of command or the header of a loop`(line: String) {
        assertThat(words(line).flatten()).doesNotContain("gh", "f", "x")
    }

    @Test
    fun `keeps the changes of the environment of each command, also of env and of a nested shell`() {
        val environments =
            listOf(
                "X=1 git push",
                "env -u A B=1 git push",
                "env -i git push",
                "X=1 bash -c \"git push\"",
                "X=1; git push"
            ).map { line -> resolve(line).commands.map { it.environment } }

        assertThat(environments).containsExactly(
            listOf(listOf("X=1")),
            listOf(listOf("-u A", "B=1")),
            listOf(listOf("-i")),
            listOf(listOf("X=1")),
            listOf(listOf("X=1"), emptyList())
        )
        assertThat(resolve("X=1; git push").commands.first().words).isEmpty()
    }

    @Test
    fun `names what it cannot follow`() {
        val unresolved =
            listOf(
                "f() { :; }",
                "function g { :; }",
                "case x in x) :;; esac",
                "alias g=gh",
                "env -S 'gh pr view'",
                "env --split-string='gh pr view'",
                $$"$GH pr view",
                $$"eval \"$CMD\"",
                $$"bash -c \"$SCRIPT\"",
                "make-script | sh"
            ).map { resolve(it).unresolved.single() }

        assertThat(unresolved).doesNotHaveDuplicates().hasSize(10)
        assertThat(unresolved).allMatch { it.startsWith("the ") }
    }

    @Test
    fun `follows no alias without a definition, and names a script file that it cannot read`() {
        val unresolved = resolve("alias; bash scripts/x.sh; bash -c; sh -o errexit scripts/y.sh").unresolved

        assertThat(unresolved).hasSize(2).allSatisfy { assertThat(it).contains("scripts/") }
    }

    @Test
    fun `follows a script file that sh, source, a dot, a redirection, or its path with a shebang runs`() {
        val scripts = mapOf("p.sh" to "#!/bin/sh\ngh pr view\n", "./p.sh" to "#!/bin/sh\ngh pr view\n")
        val lines =
            listOf(
                "sh p.sh",
                "source p.sh",
                ". p.sh",
                "sh -s < p.sh",
                "./p.sh",
                "bash -euo pipefail p.sh",
                "sh -oe pipefail p.sh",
                "sh - p.sh",
                "sh - < p.sh",
                "sh -s x < p.sh"
            )

        val found = lines.map { line -> ShellCommands.of(line) { scripts[it] }.commands.map { it.words } }

        assertThat(found).allSatisfy { assertThat(it).contains(listOf("gh", "pr", "view")) }
    }

    @Test
    fun `reads the standard input of a shell with -s, and not its arguments`() {
        val scripts = mapOf("p.sh" to "gh pr view\n", "input.sh" to "ls\n")

        val found = ShellCommands.of("sh -s p.sh < input.sh") { scripts[it] }.commands.map { it.words }

        assertThat(found).contains(listOf("ls")).doesNotContain(listOf("gh", "pr", "view"))
    }

    @Test
    fun `counts the subshells around each command and marks a command that redirects its output into a file`() {
        val commands = resolve("(cd a; ls); git push > out.txt; bash -c \"cd b\"; echo x 2>&1").commands

        assertThat(commands.map { it.depth }).containsExactly(1, 1, 0, 1, 0)
        assertThat(commands.map { it.writes }).containsExactly(false, false, true, false, false)
    }

    @Test
    fun `parses the string of nested shells up to a depth of eight`() {
        val nested = (1..8).fold("gh pr view") { line, _ -> "bash -c ${quote(line)}" }
        val deeper = "bash -c ${quote(nested)}"

        assertThat(words(nested)).contains(listOf("gh", "pr", "view"))
        assertThat(resolve(deeper).unresolved).singleElement().asString().contains("8")
    }

    private fun quote(line: String): String = "'" + line.replace("'", "'\\''") + "'"

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "bash -e -c 'gh pr view'|gh pr view",
            "sh -o errexit -c 'gh pr view'|gh pr view",
            "zsh +O x -c 'gh pr view'|gh pr view",
            "bash --norc -c -- 'gh pr view'|gh pr view",
            "dash -xc 'gh pr view' name|gh pr view",
            "ksh -c 'gh pr view'|gh pr view"
        ]
    )
    fun `parses the string of a shell after its options`(
        line: String,
        command: String
    ) {
        assertThat(words(line)).contains(command.split(' '))
    }

    @Test
    fun `reads the standard input of a shell without a string as a line`() {
        assertThat(words("bash < notes.md; printf '%s' 'gh pr view' | sh -s")).contains(listOf("gh", "pr", "view"))
    }

    @Test
    fun `finds a posting tool, a shell, or a wrapper among the arguments of another command`() {
        val found = words("sudo -u bot gh pr view; doas timeout 5 glab mr view; ssh-agent bash -c 'git push'")

        assertThat(found).contains(listOf("gh", "pr", "view"), listOf("glab", "mr", "view"), listOf("git", "push"))
        assertThat(words("echo gh pr view; grep -r gh .")).doesNotContain(listOf("gh", "pr", "view"))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '#',
        value = [
            "printf '%s' 'a b' | xargs gh x#gh x a b",
            "printf '%s' 'a b' | xargs -n 1 gh x#gh x a;gh x b",
            "printf '%s' 'a b' | xargs -n1 gh x#gh x a;gh x b",
            "printf '%s' 'a b' | xargs --max-args=1 gh x#gh x a;gh x b",
            "printf '%s' 'a,b' | xargs -d , gh x#gh x a b",
            "printf '%s' 'a,b' | xargs --delimiter=, -n 1 gh x#gh x a;gh x b",
            "printf '%s\\n' 'a b' 'c' | xargs -L 1 gh x#gh x a b;gh x c",
            "printf '%s\\n' 'a b' 'c' | xargs -l gh x#gh x a b;gh x c",
            "printf '%s\\n' 'a b' 'c' | xargs --max-lines=1 gh x#gh x a b;gh x c",
            "printf '%s\\n' a b | xargs -I {} gh x {} y#gh x a y;gh x b y",
            "printf '%s\\n' a b | xargs -i gh x {}#gh x a;gh x b",
            "printf '%s\\n' a b | xargs -iN gh x N#gh x a;gh x b",
            "printf '%s\\n' a b | xargs --replace=N gh x N#gh x a;gh x b",
            "xargs -a items.txt gh x#gh x 1 2",
            "xargs --arg-file=items.txt -n 1 gh x#gh x 1;gh x 2",
            "printf '%s' 'a' | xargs -0 -r -P 2 -s 99 -E END gh x#gh x a",
            "printf '%s' 'a' | xargs --null -- gh x#gh x a",
            "printf '%s' 'a' | xargs#echo a",
            "printf '%s' '' | xargs gh x#gh x"
        ]
    )
    fun `gives xargs the words of its standard input or of its file`(
        line: String,
        expected: String
    ) {
        val commands = expected.split(';').map { it.split(' ') }

        assertThat(words(line).filter { it.first() != "printf" }).isEqualTo(commands)
    }

    @Test
    fun `splits the input of xargs at blanks outside of quotes and keeps an escape`() {
        val line = "printf '%s' \"'a b' \\\"c d\\\" e\\\\ f\" | xargs gh x"

        assertThat(words(line).last()).containsExactly("gh", "x", "a b", "c d", "e f")
    }

    @Test
    fun `gives xargs a word that only the shell knows for an input that it cannot read`() {
        val missing = words("xargs -a missing.txt gh x").single()
        val unknown = words("make-items | xargs -I {} gh x {}").last()

        assertThat(missing).containsExactly("gh", "x", ShellLine.MARK)
        assertThat(unknown).containsExactly("gh", "x", ShellLine.MARK)
    }
}
