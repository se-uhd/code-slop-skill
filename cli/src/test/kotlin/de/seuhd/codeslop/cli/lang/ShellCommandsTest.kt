package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class ShellCommandsTest {
    private fun file(text: String) = SourceFile("x.sh", Languages.byId("shell")!!, text)

    private fun words(
        text: String,
        line: Int = 1
    ): List<List<String>> = ShellCommands(file(text)).commands(line).map { it.words }

    @Test
    fun `keeps the quotes and escapes of each word and the brackets of a condition and a substitution`() {
        val words = words($$"[[ -n \"$a\" ]] && echo \"x \\\" y\" 'z\\' $(date +%s) | cat # done\n")

        assertThat(words).containsExactly(
            listOf("[[", "-n", $$"\"$a\"", "]]"),
            listOf("echo", "\"x \\\" y\"", "'z\\'", "$(date +%s)"),
            listOf("cat")
        )
    }

    @Test
    fun `reads a quote or a backquote after a backslash outside quotes as a character`() {
        assertThat(words("echo \\` \\\" \\'; exit 0\n")).containsExactly(
            listOf("echo", "\\`", "\\\"", "\\'"),
            listOf("exit", "0")
        )
    }

    @Test
    fun `keeps an escaped backquote in backquotes and splits a condition after a closed substitution`() {
        assertThat(words("echo `a \\` b` c\n")).containsExactly(listOf("echo", "`a \\` b`", "c"))
        assertThat(words($$"x=$(a); [[ -n $x ]]\n"))
            .containsExactly(listOf("x=$(a)"), listOf("[[", "-n", $$"$x", "]]"))
        assertThat(words("echo $((1+2)); [[ a b ]]\n"))
            .containsExactly(listOf("echo", "$((1+2))"), listOf("[[", "a", "b", "]]"))
    }

    @Test
    fun `reads a group in a substitution, a reserved bracket where a command starts, and the quote of an escape`() {
        assertThat(
            words("x=$( (cd lib && pwd) ); next\n")
        ).containsExactly(listOf("x=$( (cd lib && pwd) )"), listOf("next"))
        assertThat(words("echo $(( (1+2) * 3 )); next\n"))
            .containsExactly(listOf("echo", "$(( (1+2) * 3 ))"), listOf("next"))
        assertThat(words("echo [[ ; exit 0\n")).containsExactly(listOf("echo", "[["), listOf("exit", "0"))
        assertThat(ShellCommands(file("out=$(\n(cd d && make)\n! grep -q e log\n)\nnext\n")).logical.map { it.name })
            .containsExactly("", "next")
        assertThat(words("x=$'it\\'s' ; exit 0\n")).containsExactly(listOf("x=$'it\\'s'"), listOf("exit", "0"))
    }

    @Test
    fun `opens an arithmetic bracket also after a word, and reads a parameter or a test with a group as one`() {
        val loop = ShellCommands(file("for ((i = 0; i < 3; i++)); do run a; done\n")).commands(1)

        assertThat(loop.map { it.name }).containsExactly("for", "run", "done")
        assertThat(words($$"echo ${X:?no test} next; [[ ( -n a ) && b ]]; next\n")).containsExactly(
            listOf("echo", $$"${X:?no test}", "next"),
            listOf("[[", "(", "-n", "a", ")", "&&", "b", "]]"),
            listOf("next")
        )
    }

    @Test
    fun `reads a parenthesis where a command starts as a subshell of its own, also over lines`() {
        val text =
            "(load helper)\n(cd dir; ! grep -q x log)\n{ ! grep -q y log; }\n(\n  ! grep -q z log\n)\nnext\n" +
                "function f () { ! grep -q w log; }\n"

        val commands = ShellCommands(file(text)).logical.filter { it.name !in setOf("", "}") }

        assertThat(commands.map { Triple(it.name, it.negated, it.subshells > 0) }).containsExactly(
            Triple("load", false, true),
            Triple("cd", false, true),
            Triple("grep", true, true),
            Triple("grep", true, false),
            Triple("grep", true, true),
            Triple("next", false, false),
            Triple("grep", true, false)
        )
    }

    @Test
    fun `gives the last command before the parenthesis of a subshell the operator after it, also over lines`() {
        val text =
            "(load helper)\n( (x) ) | cat\n(\n  run a\n  ! grep -q z log\n) || exit 1\n(run b;) && next\n(c &) || d\n"
        val commands = ShellCommands(file(text))

        val found = commands.logical.filter { it.name.isNotEmpty() }

        assertThat(found.map { listOf(it.name, it.operator, it.subshells) }).containsExactly(
            listOf("load", null, 1),
            listOf("x", "|", 2),
            listOf("cat", null, 0),
            listOf("run", null, 1),
            listOf("grep", "||", 1),
            listOf("exit", null, 0),
            listOf("run", "&&", 1),
            listOf("next", null, 0),
            listOf("c", "&", 1),
            listOf("d", null, 0)
        )
        assertThat(found.first().arguments).containsExactly("helper")
        assertThat(commands.commands(6).map { it.name }).containsExactly("exit")
    }

    @ParameterizedTest
    @ValueSource(strings = ["if", "while", "until", "elif", "("])
    fun `ends the condition and the subshells of a line in a string over lines at the string`(word: String) {
        val text = "run node -e '\n$word (x) {\n'\n! grep -q y log\n"
        val commands = ShellCommands(file(text))

        val after = commands.commands(4).single()

        assertThat(listOf(after.condition, after.subshells > 0)).containsExactly(false, false)
    }

    @Test
    @Timeout(value = TIMEOUT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `splits a line of many nested subshells in linear time`() {
        val text = "( ".repeat(NESTED) + "x\n"

        assertThat(ShellCommands(file(text)).logical.single().subshells).isEqualTo(NESTED)
    }

    @Test
    fun `closes a subshell only with the parenthesis that matches its own, not with that of an array or a function`() {
        val text = "(arr=(a b); ! grep -q y z)\n( f() { :; }; f )\necho a)b\n"

        val found = ShellCommands(file(text)).logical.map { listOf(it.name, it.negated, it.subshells) }

        assertThat(found).containsExactly(
            listOf("", false, 1),
            listOf("grep", true, 1),
            listOf(":", false, 1),
            listOf("}", false, 1),
            listOf("f", false, 1),
            listOf("echo", false, 0)
        )
    }

    @Test
    fun `joins a word over a backslash at the end of a line, and ends a quote of a substitution at its own quote`() {
        val text = "load hel\\\nper\nload \\\n  x\necho 'a $(b'\nrun c\n"

        assertThat(ShellCommands(file(text)).logical.map { it.words }).containsExactly(
            listOf("load", "helper"),
            listOf("load", "x"),
            listOf("echo", "'a $(b'"),
            listOf("run", "c")
        )
        assertThat(ShellCommands(file("echo 'a $(b\nc'\nnext\n")).logical.map { it.words })
            .containsExactly(listOf("echo", "'a $(b\nc'"), listOf("next"))
    }

    @Test
    fun `gives the words before the name and the operands without the redirections`() {
        val command = ShellCommands(file("then ! X=1 grep -q > out 2>err x <in y\n")).commands(1).single()

        assertThat(command.head).isEqualTo(3)
        assertThat(command.operands).containsExactly("-q", "x", "y")
        assertThat(ShellCommands.operands(listOf("cat", ">", "out", "2>err", "x"), 1)).containsExactly(4)
    }

    @Test
    fun `removes the quotes and the escapes of a word as the shell does`() {
        val words =
            listOf("my\\ helper", "\"a\\\\b\"", "\"a\\b\"", $$"a\\$b", "'a\\b'", "\"it\\'s\"", "helpers\\/x", "a\\\nb")

        assertThat(words.map(ShellCommands::unquoted))
            .containsExactly("my helper", "a\\b", "a\\b", $$"a$b", "a\\b", "it\\'s", "helpers/x", "ab")
        assertThat(ShellCommands.unquoted("'a\\\"b'")).isEqualTo("a\\\"b")
    }

    @Test
    fun `carries the condition of if and while over its lines up to then or do`() {
        val text = "if\n  [[ -n x ]]\nthen\n  run a\nfi\nwhile\n  ! grep -q ready log\ndo\n  run b\ndone\n"
        val commands = ShellCommands(file(text))

        val conditions = (1..10).flatMap { commands.commands(it) }.filter { it.name.isNotEmpty() }

        assertThat(conditions.map { it.name to it.condition }).containsExactly(
            "[[" to true,
            "run" to false,
            "fi" to false,
            "grep" to true,
            "run" to false,
            "done" to false
        )
    }

    @Test
    fun `takes the condition from the last keyword before the command name`() {
        val text = "for f in a; do if ! grep -q x f; then :; fi; done\nif a; then :\nelse if grep x; then :; fi; fi\n"

        assertThat(ShellCommands(file(text)).logical.filter { it.name == "grep" }.map { it.condition })
            .containsExactly(true, true)
    }

    @Test
    fun `gives the commands of a substitution after an escaped quote, in backquotes, and over lines`() {
        val text = "echo It\\'s; out=$(run a)\ny=`run b`\nz=`\nrun c\n`\nexit 0\n"
        val commands = ShellCommands(file(text))

        assertThat(commands.substitutions(text.indices).flatMap { it.commands }.map { it.words })
            .containsExactly(listOf("run", "a"), listOf("run", "b"), listOf("run", "c"))
        assertThat(
            commands.logical.map {
                it.words.first()
            }
        ).containsExactly("echo", "out=$(run a)", "y=`run b`", "z=`\nrun c\n`", "exit")
    }

    @Test
    fun `leaves out a comment of any length, also a bare hash`() {
        val text = "run a # note\nrun b #\n"

        assertThat(listOf(1, 2).map { words(text, it) })
            .containsExactly(listOf(listOf("run", "a")), listOf(listOf("run", "b")))
    }

    @Test
    fun `gives a command over lines to the line where it starts, and not to a line inside a quote over lines`() {
        val commands = ShellCommands(file("run cmd \"usage\nsleep 5\nskip\"\nnext\n"))

        assertThat((1..4).map { line -> commands.commands(line).map { it.name } })
            .containsExactly(listOf("run"), emptyList(), emptyList(), listOf("next"))
    }

    @Test
    @Timeout(value = TIMEOUT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads an array over many lines in linear time`() {
        val text = "a=(\n" + "  \"x y\"\n".repeat(NESTED) + ")\nnext\n"

        val found = ShellCommands(file(text)).logical

        assertThat(found.map { it.name }).containsExactly("", "next")
        assertThat(found.first().words).hasSize(1)
    }

    @Test
    fun `reads an array that does not close as a line of its own, and a chain of arrays over lines as one`() {
        val open = ShellCommands(file("a=( x\nrun y || true\nnext\n")).logical
        val chain = ShellCommands(file("a=(\n x\n); b=(\n y\n)\nc=(1) d=(\n z\n)\nnext\n")).logical
        val after = ShellCommands(file("a=( x\nb=(\n y\n)\nnext\n")).logical

        assertThat(open.map { it.name }).containsExactly("", "run", "true", "next")
        assertThat(chain.map { it.name }).containsExactly("", "", "", "next")
        assertThat(after.map { it.name }).contains("y", "next")
    }

    @Test
    fun `gives the parenthesis of a subshell the span of its one character, also alone on its line`() {
        val inline = ShellCommands(file("x; ( y )\n")).logical.last()
        val alone = ShellCommands(file("(\n  y\n)\n")).logical.first()

        assertThat(inline.words.first() to inline.spans.first()).isEqualTo("(" to (3 until 4))
        assertThat(listOf(alone.words, alone.offset, alone.end)).containsExactly(listOf("("), 0, 1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            ">&2 exit 0", "> /dev/null exit 0", "2>&1 exit 0", "<<<x exit 0", "X=1 >out exit 0", "X+=1 a[2]=x exit 0"
        ]
    )
    fun `reads a redirection before the name as a word of the head, as the shell does`(line: String) {
        val command = ShellCommands(file("$line\n")).logical.single()

        assertThat(listOf(command.name, command.arguments)).containsExactly("exit", listOf("0"))
    }

    @Test
    fun `gives the words that run behind the wrappers, and none after a query`() {
        val found = ShellCommands(file("env LC_ALL=C grep -q x log\ncommand -v git\n! grep y z\n")).logical

        assertThat(found.map { it.running }).containsExactly(
            listOf("grep", "-q", "x", "log"),
            emptyList(),
            listOf("grep", "y", "z")
        )
    }

    @Test
    fun `reads an array with blanks or over lines as one word of an assignment that does not run a command`() {
        val found = ShellCommands(file("cmd=( a \"b c\" )\nlist=(\n  x\n  y)\nnext\n")).logical

        assertThat(found.map { it.name }).containsExactly("", "", "next")
        assertThat(found.map { it.words.size }).containsExactly(1, 1, 1)
    }

    @Test
    fun `reads the last command over a backslash whole, also without a final line feed`() {
        assertThat(words("echo a \\\n  b")).containsExactly(listOf("echo", "a", "b"))
        assertThat(words("echo a \\\n  b\n")).containsExactly(listOf("echo", "a", "b"))
    }

    @Test
    fun `gives the commands of each line by the line where each logical command starts`() {
        val array = ShellCommands(file("(arr=(a b); ! grep -q y z)\n"))
        val quoted = ShellCommands(file("(echo \"a\nb\" | grep -q b)\n"))

        assertThat(array.commands(1)).isEqualTo(array.logical)
        assertThat(quoted.commands(2).map { it.name to it.subshells }).containsExactly("grep" to 1)
    }

    @Test
    fun `reads a substitution after a quote with a backslash, but not one after a backslash or in a dollar quote`() {
        val names = { text: String -> ShellCommands(file(text)).all.map { it.name } }

        assertThat(names("echo \\$(sleep 2)\n")).containsExactly("echo")
        assertThat(names("echo $'a $(x)'\n")).containsExactly("echo")
        assertThat(names("echo 'a\\' $(sleep 1)\n")).containsExactly("echo", "sleep")
        assertThat(names("echo \"a \\\" 'b\" $(sleep 1)\n")).containsExactly("echo", "sleep")
    }

    @Test
    fun `closes a subshell in a substitution, and reads an unclosed backquote at the end of the file`() {
        val all = ShellCommands(file("x=$( (cd lib && pwd) )\n")).all

        assertThat(all.drop(1).map { listOf(it.name, it.subshells) })
            .containsExactly(listOf("cd", 1), listOf("pwd", 1))
        assertThat(ShellCommands(file("echo `ls")).all.map { it.name }).contains("echo")
        assertThat(ShellCommands(file("echo `ls\n")).all.map { it.name }).contains("echo")
    }

    @Test
    fun `keeps a backslash at the end of a line in an open double quote`() {
        assertThat(words("echo \"a \\\nb\"\n")).containsExactly(listOf("echo", "\"a \\\nb\""))
    }

    @Test
    fun `gives the offsets of each command in the file`() {
        val file = file("echo a | grep -q b\n  run x; done\n")
        val commands = ShellCommands(file)

        val texts = listOf(1, 2).flatMap { commands.commands(it) }.map { file.text.substring(it.offset, it.end) }

        assertThat(texts).containsExactly("echo a", "grep -q b", "run x", "done")
    }

    @Test
    fun `gives the commands of the outermost substitutions in a range, but not of one in single quotes`() {
        val text = """[ "$(greet "$(say "Let's go")" 'a (b' \" x)" = "$(id -u)" ] && echo '$(no)'""" + "\n"
        val commands = ShellCommands(file(text))

        val words = commands.substitutions(text.indices).flatMap { it.commands }.map { it.words }

        assertThat(words).containsExactly(
            listOf("greet", "\"$(say \"Let's go\")\"", "'a (b'", "\\\"", "x"),
            listOf("id", "-u")
        )
        assertThat(commands.substitutions(0..text.indexOf(" = ")).flatMap { it.commands }.map { it.words }).hasSize(1)
    }

    @Test
    fun `finds the command that holds an offset, also on its next line, and none outside every command`() {
        val text = "run agent \\\n  --limit 1 # note\n\ny=2\n"
        val commands = ShellCommands(file(text))
        val offsets = listOf("agent", "--limit", "note", "\n\n", "y=").map(text::indexOf)

        val found = offsets.map { commands.at(it)?.words?.first() }

        assertThat(found).containsExactly("run", "run", null, null, "y=2")
    }

    @ParameterizedTest
    @ValueSource(strings = [$$"${y%%(*}", $$"${y%%)*}"])
    fun `ends a substitution at its own parenthesis after a parenthesis inside a parameter`(parameter: String) {
        val text = "n=$(echo $parameter)\nx=1\n"
        val commands = ShellCommands(file(text))
        val substitution = listOf("echo", parameter)

        assertThat(commands.logical.map { it.words }).containsExactly(listOf("n=$(echo $parameter)"), listOf("x=1"))
        assertThat(commands.substitutions(text.indices).map { found -> found.commands.map { it.words } })
            .containsExactly(listOf(substitution))
        assertThat(commands.all.map { it.words })
            .containsExactly(listOf("n=$(echo $parameter)"), substitution, listOf("x=1"))
    }

    @Test
    fun `ends a substitution at its own parenthesis after an arithmetic expansion inside it`() {
        val arithmetic = "x=$(head -c $((n + 1)) /dev/zero | wc -c)\n"
        val substitution = ShellCommands(file(arithmetic)).substitutions(arithmetic.indices).single()
        assertThat(substitution.commands.map { it.words })
            .containsExactly(listOf("head", "-c", "$((n + 1))", "/dev/zero"), listOf("wc", "-c"))
    }

    @Test
    fun `joins a closed array in a substitution on every call, also before an array that never closes`() {
        val text = "x=`\na=(\n1\n)\nb=(\n2\n`\nnext\n"
        val commands = ShellCommands(file(text))
        val words = {
            commands
                .substitutions(text.indices)
                .single()
                .commands
                .map { it.words }
        }
        val first = words()

        assertThat(first).containsExactly(listOf("a=(\n1\n)"), listOf("b=("), listOf("2"))
        assertThat(words()).isEqualTo(first)
        assertThat(commands.all.map { it.words }).contains(listOf("a=(\n1\n)"))
    }

    @ParameterizedTest
    @MethodSource("frames")
    fun `continues a command over a line break inside each frame of a substitution or a parameter`(
        opener: String,
        stop: Char
    ) {
        val commands = ShellCommands(file("echo ${opener}a\nb$stop\nnext\n")).logical

        assertThat(commands.map { it.name }).containsExactly("echo", "next")
    }

    @Test
    fun `steps over a whole operator and keeps an ampersand redirection in its word`() {
        val split =
            listOf("a &&>out\n", "a ;;&>out\n", "cmd &>log; next\n").map { text ->
                ShellCommands(file(text)).logical.map { it.words to it.operator }
            }
        val first = ShellCommands(file("a&&b\n")).logical.first()

        assertThat(split).containsExactly(
            listOf(listOf("a") to "&&", listOf(">out") to null),
            listOf(listOf("a") to ";;&", listOf(">out") to null),
            listOf(listOf("cmd", "&>log") to ";", listOf("next") to null)
        )
        assertThat(first.end to first.spans).isEqualTo(1 to listOf(0 until 1))
    }

    @Test
    fun `reads an escaped backquote inside backquotes as a part of the substitution`() {
        val text = "out=`echo a\\`b`\n"

        val words = ShellCommands(file(text)).substitutions(text.indices).flatMap { it.commands }.map { it.words }

        assertThat(words).containsExactly(listOf("echo", "a\\`b"))
    }

    @Test
    fun `reads an escaped quote, a group in parentheses, and a backslash in single quotes in a substitution`() {
        val text = """echo "$(greet "a \" ) b")" "$(count (a) b)" "$(say 'c\' d)" 'x $(no)'""" + "\n"
        val commands = ShellCommands(file(text))

        val words = commands.substitutions(text.indices).flatMap { it.commands }.map { it.words }

        assertThat(words).containsExactly(
            listOf("greet", "\"a \\\" ) b\""),
            listOf("count", "(a)", "b"),
            listOf("say", "'c\\'", "d")
        )
    }

    @Test
    fun `starts a command after the pattern of a case clause and ends the clause at its terminator`() {
        val text = $$"case $1 in\n    a) printf '%s' 'x' ;;\n    b | 'c d') echo y ;& e) : ;;&\nesac\n"
        val commands = ShellCommands(file(text))

        val found = (1..4).flatMap { commands.commands(it) }.map { it.words to it.operator }

        assertThat(found).containsExactly(
            listOf("case", $$"$1", "in") to null,
            listOf("printf", "'%s'", "'x'") to ";;",
            listOf("echo", "y") to ";&",
            listOf(":") to ";;&",
            listOf("esac") to null
        )
    }

    @Test
    fun `splits a case statement on one line and in a substitution at its patterns`() {
        val text = $$"case $x in h) run a ;; i) run b ;; esac\ny=\"$(case $x in j) echo c ;; esac)\"\n"
        val commands = ShellCommands(file(text))
        val substituted = commands.substitutions(text.indexOf("y=") until text.length).flatMap { it.commands }

        assertThat(words(text)).containsExactly(
            listOf("case", $$"$x", "in"),
            listOf("run", "a"),
            listOf("run", "b"),
            listOf("esac")
        )
        assertThat(substituted.map { it.words }).containsExactly(
            listOf("case", $$"$x", "in"),
            listOf("echo", "c"),
            listOf("esac")
        )
    }

    @Test
    fun `reads a command over its continuation lines and its quotes and substitutions on several lines`() {
        val text =
            $$"""
            [ "$(jq -cS -L "$SOURCE_DIR/lib" --argjson services "$SECTION" \
                'include "mac-report"; .services = $services | report | .services' \
                fixture.json)" = "$(sorted "$SECTION")" ]
            echo 'a
            b' | cat
            """.trimIndent() + "\n"
        val file = file(text)

        val all = ShellCommands(file).all

        assertThat(all.map { it.name }).containsExactly("[", "jq", "sorted", "echo", "cat")
        assertThat(all[1].words).containsExactly(
            "jq",
            "-cS",
            "-L",
            $$"\"$SOURCE_DIR/lib\"",
            "--argjson",
            "services",
            $$"\"$SECTION\"",
            $$"'include \"mac-report\"; .services = $services | report | .services'",
            "fixture.json"
        )
        assertThat(all[1].spans.map { file.text.substring(it) }).isEqualTo(all[1].words)
        assertThat(all.map { file.lineOf(it.offset) }).containsExactly(1, 1, 3, 4, 5)
        assertThat(all[3].words).containsExactly("echo", "'a\nb'")
    }

    @Test
    fun `reads the substitutions inside a substitution, and ends an open quote or substitution at its line`() {
        val text = "x=\"$(sorted \"$(jq -c .a f)\")\"\necho 'open\nnext\necho \"$(cut\nlast\n"
        val commands = ShellCommands(file(text))

        assertThat(commands.all.map { it.words }).containsExactly(
            listOf("x=\"$(sorted \"$(jq -c .a f)\")\""),
            listOf("sorted", "\"$(jq -c .a f)\""),
            listOf("jq", "-c", ".a", "f"),
            listOf("echo", "'open"),
            listOf("next"),
            listOf("echo", "\"$(cut"),
            listOf("cut"),
            listOf("last")
        )
    }

    @Test
    fun `ends an open substitution at the end of its range`() {
        val text = "assert_equal \"$(greet x\" y\n"
        val commands = ShellCommands(file(text))

        val substitution = commands.substitutions(0 until text.indexOf(" y")).single()

        assertThat(substitution.commands.single().words).containsExactly("greet", "x\"")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
        const val NESTED = 20_000

        @JvmStatic
        fun frames(): List<Arguments> = listOf(Arguments.of("$(", ')'), Arguments.of($$"${", '}'))
    }
}
