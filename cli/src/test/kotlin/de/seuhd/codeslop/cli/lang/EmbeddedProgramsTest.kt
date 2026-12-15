package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * Programs of awk, perl, sed, and jq embedded in a shell script, with real cases from `mac/agent.sh` of seuhd-infra at
 * 1181d5c. The cases cover the options of each interpreter, the positions of a command, and a program in a heredoc.
 */
class EmbeddedProgramsTest {
    private val shell = checkNotNull(Languages.byId("shell"))

    private fun programs(text: String): List<Pair<String, String>> =
        Lexer.lex(text, Syntax.Shell).programs.map { it.language.id to text.substring(it.span.range) }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("arguments")
    fun `finds the programs among the arguments of an interpreter`(
        language: String,
        arguments: List<String>,
        expected: ProgramArguments.Found
    ) {
        val form = checkNotNull(checkNotNull(Languages.byId(language)).programs)

        assertThat(form.find(arguments)).isEqualTo(expected)
    }

    @Test
    fun `takes the first argument as the file of the program only in perl, and as the program elsewhere`() {
        val forms = Languages.all.filter { it.programs != null }.associate { it.id to checkNotNull(it.programs).first }

        assertThat(forms).containsExactlyInAnyOrderEntriesOf(
            mapOf("awk" to true, "jq" to true, "perl" to false, "sed" to true)
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("commands")
    fun `finds the program of an interpreter in a string of a command, also after another command`(
        text: String,
        expected: List<Pair<String, String>>
    ) {
        assertThat(programs(text)).isEqualTo(expected)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("redirections")
    fun `does not read a redirection or its target as an argument, or a quoted number as a descriptor`(
        text: String,
        expected: String
    ) {
        assertThat(programs(text)).containsExactly("awk" to expected)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("heredocs")
    fun `takes a heredoc as a program only where the interpreter reads its program on stdin`(
        text: String,
        expected: List<Pair<String, String>>
    ) {
        assertThat(programs(text)).isEqualTo(expected)
    }

    @Test
    fun `gives each program as a source file of its language with the offsets and lines of the script`() {
        val text = "#!/usr/bin/env bash\nports=$(awk '/^p/ { pid = 1 }\n    # A comment of awk.\n    { print pid }')\n"
        val file = SourceFile("mac/agent.sh", shell, text)

        val program = file.programs.single()
        val span = file.embedded.single().span

        assertThat(program.language.id).isEqualTo("awk")
        assertThat(program.text).hasSameSizeAs(text)
        assertThat(program.lineOf(program.comments.single().start)).isEqualTo(3)
        assertThat(program.lines[0]).isBlank()
        assertThat(program.text.substring(span.range)).isEqualTo(text.substring(span.range)).startsWith("/^p/")
    }

    @Test
    fun `does not read a line of a program as a command of the shell`() {
        val text =
            $$"perl -e 'my $wait = shift;\n    until (flock $lock, LOCK_EX) { exit 75 if $wait-- <= 0; sleep 1 }' 3\n" +
                "jq -n '{a: 1}' >out; sleep 2\n"
        val commands = ShellCommands(SourceFile("a.sh", shell, text))

        val words = (1..3).flatMap { commands.commands(it) }.map { it.words }

        assertThat(words.filter { it.first() == "sleep" }).containsExactly(listOf("sleep", "2"))
        assertThat(words.flatten()).doesNotContain("until", "exit")
    }

    companion object {
        private fun found(
            vararg words: Int,
            stdin: Boolean = false
        ) = ProgramArguments.Found(words.toList(), stdin)

        private val none = emptyList<Pair<String, String>>()

        @JvmStatic
        fun arguments(): List<Arguments> =
            listOf(
                Arguments.of("jq", listOf("-cn", "--arg", "a", $$"\"$x\"", $$"'{a: $a}'"), found(4)),
                Arguments.of("jq", listOf("-c", "-L", "lib", "--indent", "2", "'.x'", "file"), found(5)),
                Arguments.of("jq", listOf("-f", "/dev/stdin", "file"), found(stdin = true)),
                Arguments.of("jq", listOf("--from-file", "filter.jq"), found()),
                Arguments.of("awk", listOf("-F", "'\\t'", $$"'{ print $1 }'", "-"), found(2)),
                Arguments.of("awk", listOf("-vmax=3", "-F:", "'NR <= max'"), found(2)),
                Arguments.of("awk", listOf("--", "'{ print }'", "file"), found(1)),
                Arguments.of("awk", listOf("-f", "-", "file"), found(stdin = true)),
                Arguments.of("perl", listOf("-ne", "'print'", "file"), found(1)),
                Arguments.of("perl", listOf("-e", "'a;'", "-e", "'b;'"), found(1, 3)),
                Arguments.of("perl", listOf("-i.bak", "-Mfeature=say", "-pe", "'s/a/b/'", "f"), found(3)),
                Arguments.of("perl", listOf("-e'print 1'"), found()),
                Arguments.of("perl", listOf("-e"), found()),
                Arguments.of("perl", listOf("script.pl", "x"), found()),
                Arguments.of("perl", emptyList<String>(), found(stdin = true)),
                Arguments.of("perl", listOf("-w", "-", "x"), found(stdin = true)),
                Arguments.of("sed", listOf("-n", "'s/a/b/p'", "file"), found(1)),
                Arguments.of("sed", listOf("-e", "'s/a/b/'", "--expression", "'/^$/d'", "file"), found(1, 3)),
                Arguments.of("sed", listOf("--expression=s/a/b/", "file"), found()),
                Arguments.of("sed", listOf("-i", "-l", "80", "'s/a/b/'", "file"), found(3)),
                Arguments.of("sed", listOf("-f", "script.sed", "file"), found())
            )

        @JvmStatic
        fun commands(): List<Arguments> =
            listOf(
                Arguments.of($$"uid=$(awk '{print $3}' <<<\"$listing\")\n", listOf("awk" to $$"{print $3}")),
                Arguments.of(
                    $$"with_timeout \"$LSOF_SECONDS\" perl -e 'for my $pid (@ARGV) {\n    print $pid;\n}' \"$@\"\n",
                    listOf("perl" to $$"for my $pid (@ARGV) {\n    print $pid;\n}")
                ),
                Arguments.of(
                    $$"jq -cn --arg path \"${path:0:MAX_PATH}\" \\\n    '{path: $path}' ||\n    return 1\n",
                    listOf("jq" to $$"{path: $path}")
                ),
                Arguments.of(
                    $$"done < <(awk -F '\\t' 'FNR == NR { next }' <(printf '%s\\n' \"$paths\") | sort)\n",
                    listOf("awk" to "FNR == NR { next }")
                ),
                Arguments.of(
                    $$"x=\"$(LC_ALL=C ps -o etime= | /usr/bin/awk -F '[-:]' \"{ print \\$NF }\")\"\n",
                    listOf("awk" to $$"{ print \\$NF }")
                ),
                Arguments.of($$"awk <<<\"$out\" '{ print }'\n", listOf("awk" to "{ print }")),
                Arguments.of("sed -n $'s/a/b/p' f; jq '.x'>out\n", listOf("sed" to "s/a/b/p", "jq" to ".x")),
                Arguments.of(
                    "if jq -e '.ok' f; then awk 'END { print NR }' f; fi\n",
                    listOf("jq" to ".ok", "awk" to "END { print NR }")
                ),
                Arguments.of("LC_ALL=C \\\n    awk '{ print }' 2>/dev/null\n", listOf("awk" to "{ print }")),
                Arguments.of($$"jq '.a | '\"$b\"' | .c' f\n", none),
                Arguments.of("jq \"$(cat filter.jq)\" f\n", none),
                Arguments.of("\"jq\" '.a' f\nprintf '%s' jq\n'.x'\n", none),
                Arguments.of("jq -n \\\n'.x'\n", listOf("jq" to ".x")),
                Arguments.of("awk '{ print }'\\; f\n", none),
                Arguments.of("awk x'{ print }' f\nawk '{ print }'x f\n", none),
                Arguments.of("\\awk '{ print }' f\n", listOf("awk" to "{ print }")),
                Arguments.of($$"\"$BIN/jq\" -n '.x'\nsay \"jq\" \"a message or not\"\n", listOf("jq" to ".x")),
                Arguments.of("jq>out -n '.x'\n", listOf("jq" to ".x"))
            )

        @JvmStatic
        fun redirections(): List<Arguments> =
            listOf(
                Arguments.of("awk >&2 '{ print }' f\n", "{ print }"),
                Arguments.of("awk &>/dev/null '{ print }' f\n", "{ print }"),
                Arguments.of("awk <&3 '{ print }' f\n", "{ print }"),
                Arguments.of("awk >|out '{ print }' f\n", "{ print }"),
                Arguments.of("awk 2>/dev/null '{ print }' f\n", "{ print }"),
                Arguments.of("awk > out '{ print }' f\n", "{ print }"),
                Arguments.of($$"awk <<< \"$x\" '{ print }'\n", "{ print }"),
                Arguments.of("awk 3<<'EOF' '{ print }'\ndata\nEOF\n", "{ print }"),
                Arguments.of("awk \"2\">/dev/null '{ print }' f\n", "2")
            )

        @JvmStatic
        fun heredocs(): List<Arguments> =
            listOf(
                Arguments.of("perl <<'EOF'\nprint 1;\nEOF\n", listOf("perl" to "print 1;\n")),
                Arguments.of("perl<<'EOF'\nprint 2;\nEOF\n", listOf("perl" to "print 2;\n")),
                Arguments.of($$"x=$(perl - a <<EOF | sort\nprint $x;\nEOF\n)\n", listOf("perl" to $$"print $x;\n")),
                Arguments.of("awk -f /dev/stdin data <<'EOF'\n{ print }\nEOF\n", listOf("awk" to "{ print }\n")),
                Arguments.of("jq '.a' <<'EOF'\n{\"a\": 1}\nEOF\n", listOf("jq" to ".a")),
                Arguments.of("perl script.pl <<'EOF'\ndata\nEOF\n", none),
                Arguments.of("perl 3<<'EOF'\ndata\nEOF\n", none)
            )
    }
}
