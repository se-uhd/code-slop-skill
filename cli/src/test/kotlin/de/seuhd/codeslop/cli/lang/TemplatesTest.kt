package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class TemplatesTest {
    private fun file(
        language: String,
        text: String,
        path: String = "a"
    ) = SourceFile(path, Languages.byId(language)!!, text)

    private fun strings(file: SourceFile): List<String> = file.strings.map { file.text.substring(it.range) }

    private fun rendered(file: SourceFile): List<String> = file.tokens.indices.map { file.tokens.render(it..it) }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("templates", "scriptTemplates", "formatStrings")
    fun `the code of a template is code, and each literal part of it is a string`(
        language: String,
        text: String,
        tokens: String,
        parts: List<String>
    ) {
        val file = file(language, text)

        assertThat(file.tokens.render(file.tokens.indices)).isEqualTo(tokens)
        assertThat(strings(file)).isEqualTo(parts)
    }

    @Test
    fun `the code shows the interpolation, and blanks the literal parts and the delimiters`() {
        val kotlin = file("kotlin", $$"f(\"a ${g(1)} b\")")
        val swift = file("swift", "f(\"a \\(g(1)) b\")")

        assertThat(kotlin.code).isEqualTo("f(\"    g(1)   \")")
        assertThat(swift.code).isEqualTo("f(\"    g(1)   \")")
    }

    @Test
    fun `a template keeps the comments of its interpolation apart from its text`() {
        val file = file("kotlin", $$"f(\"a ${g(/* one */ 1)} // b\") // two\n")

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("/* one */", "// two")
        assertThat(rendered(file)).containsExactly("f", "(", "\"a \"", "g", "(", "1", ")", "\" // b\"", ")")
    }

    @Test
    fun `a template that the text ends in keeps the code of its interpolation`() {
        assertThat(rendered(file("kotlin", $$"f(\"a ${g(1"))).containsExactly("f", "(", "\"a \"", "g", "(", "1")
        assertThat(rendered(file("kotlin", $$"f(\"a $bc"))).containsExactly("f", "(", "\"a \"", "bc")
        assertThat(rendered(file("typescript", $$"f(`a ${g(1)}")))
            .containsExactly("f", "(", "\"a \"", "g", "(", "1", ")", "\"\"")
    }

    @Test
    fun `a template in a JSX element that is no element is read once`() {
        val file = file("typescript", $$"const f = <T,>(v: T) => `a ${v}`;\nconst g = <div title={`b ${w}`}\n", "a.tsx")

        assertThat(rendered(file))
            .containsSequence("\"a \"", "v", "\"\"")
            .containsSequence("\"b \"", "w", "\"\"")
        assertThat(strings(file)).containsExactly("a ", "", "b ", "")
    }

    @Test
    fun `the literal of a part of a template spans the template, and its text is the text as written`() {
        val file = file("kotlin", $$"f(\"a ${g(\"b ${c}\")} d\", \"e\")")
        val tokens = file.tokens
        val first = tokens.indexAt(file.text.indexOf('"'))
        val literal = tokens.literals.of(first)

        assertThat(tokens.literals.text(literal)).isEqualTo($$"a ${g(\"b ${c}\")} d")
        assertThat(tokens.literals.of(literal.last)).isEqualTo(literal)
        assertThat(tokens.literals.among(tokens.indices).map { tokens.literals.text(it) })
            .containsExactly($$"a ${g(\"b ${c}\")} d", "e")
        assertThat(literal in tokens.literals).isTrue()
        assertThat(literal.first..<literal.last in tokens.literals).isFalse()
    }

    @Test
    fun `a plain string literal is a literal of its one token`() {
        val tokens = file("typescript", "f(`a`, \"b\", c)").tokens

        assertThat(tokens.literals.of(2)).isEqualTo(2..2)
        assertThat(tokens.literals.text(2..2)).isEqualTo("a")
        assertThat(tokens.literals.among(tokens.indices)).containsExactly(2..2, 4..4)
        assertThat(6..6 in tokens.literals).isFalse()
    }

    @Test
    fun `a shell string shows its command substitutions as code, and keeps other expansions as text`() {
        val file = file("shell", $$": \"a $(sleep 1) b `date` c ${x:-'d'} $((1 + 2))\"\n")

        assertThat(file.code).contains("sleep 1", "(1 + 2)").doesNotContain("x:-", "date")
        assertThat(strings(file)).containsExactly("a ", $$" b `date` c ${x:-'d'} ", "")
    }

    @Test
    fun `a shell substitution in a string holds strings and comments of its own`() {
        val file = file("shell", "x=\"$(echo \")\" # one\n)\" # two\n")

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("# one", "# two")
        assertThat(strings(file)).containsExactly("", ")", "")
    }

    @Test
    fun `the field of an f-string keeps the comments of its code, and its format spec is text`() {
        val file = file("python", "f\"\"\"a {\n    x  # the count\n} {n:#x} {d:%H:%M} b\"\"\"\n# done\n")

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("# the count", "# done")
        assertThat(rendered(file)).containsExactly("f", "\"a \"", "x", "\" \"", "n", "\" \"", "d", "\" b\"")
    }

    @Test
    fun `an f-string that the text or the line ends in keeps the code of its field`() {
        assertThat(rendered(file("python", "f\"{x"))).containsExactly("f", "\"\"", "x")
        assertThat(rendered(file("python", "f'{x:>{w"))).containsExactly("f", "\"\"", "x", "\"\"", "w")
        assertThat(rendered(file("python", "f\"{x= "))).containsExactly("f", "\"\"", "x", "=")
        assertThat(rendered(file("python", "f'{x:>\nprint(y)")))
            .containsExactly("f", "\"\"", "x", "\"\"", "print", "(", "y", ")")
        assertThat(rendered(file("python", "f'a {b}\nc'"))).containsExactly("f", "\"a \"", "b", "\"\"", "c", "\"\"")
    }

    @Test
    fun `the literal of an f-string is its text as written`() {
        val tokens = file("python", "print(f\"Read {len(xs)} of {', '.join(xs)}.\")").tokens
        val literals = tokens.literals.among(tokens.indices)

        assertThat(literals.map { tokens.literals.text(it) }).containsExactly("Read {len(xs)} of {', '.join(xs)}.")
    }

    @Test
    fun `a heredoc body is one string up to the line of its delimiter, also with substitutions`() {
        val file = file("shell", "cat <<EOF\na $(sleep 1) b\nEOF\necho end\n")
        val tokens = file.tokens

        assertThat(strings(file)).containsExactly("a $(sleep 1) b\n")
        assertThat(file.code).contains("echo end").doesNotContain("sleep")
        assertThat(
            tokens.literals.among(tokens.indices).map { tokens.literals.text(it) }
        ).containsExactly("a $(sleep 1) b\n")
    }

    @Test
    fun `the body of a heredoc ends at the line of its delimiter, after the tabs that dash strips`() {
        val dash = file("shell", "\tcat <<-EOF\n\tx\n\t\tEOF\necho $(pwd)\n")
        val plain = file("shell", "cat <<EOF\n\tEOF\nEOF \nx\nEOF\necho end\n")
        val spaces = file("shell", "cat <<-EOF\n  EOF\nEOF\necho end\n")

        assertThat(strings(dash)).containsExactly("\tx\n")
        assertThat(dash.code).contains("echo", "pwd")
        assertThat(strings(plain)).containsExactly("\tEOF\nEOF \nx\n")
        assertThat(plain.code).contains("echo end")
        assertThat(strings(spaces)).containsExactly("  EOF\n")
    }

    @Test
    fun `the heredocs of one line follow each other, and a here-string opens none`() {
        val file = file("shell", $$"cat <<A - <<B\na\nA\nb\nB\ngrep x <<<\"$y\"\necho end\n")

        assertThat(file.unquoted.map { file.text.substring(it.range) }).containsExactly("a\n", "b\n")
        assertThat(file.code).contains("grep x", "echo end")
    }

    companion object {
        @JvmStatic
        fun templates(): List<Arguments> =
            listOf(
                Arguments.of(
                    "kotlin",
                    $$"println(\"waited ${Thread.sleep(100)} ms\")",
                    "println ( \"waited \" Thread . sleep ( 100 ) \" ms\" )",
                    listOf("waited ", " ms")
                ),
                Arguments.of(
                    "kotlin",
                    $$"f(\"a ${g(\"b ${h(1)} c\")} d\")",
                    "f ( \"a \" g ( \"b \" h ( 1 ) \" c\" ) \" d\" )",
                    listOf("a ", "b ", " c", " d")
                ),
                Arguments.of(
                    "kotlin",
                    $$"f(\"${xs.map { \"${it}\" }}\")",
                    "f ( \"\" xs . map { \"\" it \"\" } \"\" )",
                    listOf("", "", "", "")
                ),
                Arguments.of(
                    "kotlin",
                    $$"f(\"at most $MAX_NOTE, $a$b\")",
                    "f ( \"at most \" MAX_NOTE \", \" a \"\" b \"\" )",
                    listOf("at most ", ", ", "", "")
                ),
                Arguments.of(
                    "kotlin",
                    $$"f(\"\\$x $1 $ $_y\")",
                    $$"f ( \"\\$x $1 $ \" _y \"\" )",
                    listOf($$"\\$x $1 $ ", "")
                ),
                Arguments.of(
                    "kotlin",
                    $$"f(\"\"\"a ${g(1)} $b\"\"\"\"\")",
                    "f ( \"a \" g ( 1 ) \" \" b \"\"\"\" )",
                    listOf("a ", " ", "\"\"")
                )
            )

        @JvmStatic
        fun scriptTemplates(): List<Arguments> =
            listOf(
                Arguments.of(
                    "typescript",
                    $$"f(`${await page.waitForTimeout(1000)}`)",
                    "f ( \"\" await page . waitForTimeout ( 1000 ) \"\" )",
                    listOf("", "")
                ),
                Arguments.of(
                    "typescript",
                    $$"f(`a ${`b ${c}`} \\${d} ${ {e: 1}.e }`)",
                    $$"f ( \"a \" \"b \" c \"\" \" \\${d} \" { e : 1 } . e \"\" )",
                    listOf("a ", "b ", "", $$" \\${d} ", "")
                ),
                Arguments.of(
                    "typescript",
                    $$"f(String.raw`a ${b}`)",
                    "f ( String . raw \"a \" b \"\" )",
                    listOf("a ", "")
                ),
                Arguments.of(
                    "swift",
                    "f(\"waited \\(sleep(1)) s \\\\(x)\")",
                    "f ( \"waited \" sleep ( 1 ) \" s \\\\(x)\" )",
                    listOf("waited ", " s \\\\(x)")
                ),
                Arguments.of(
                    "swift",
                    "f(#\"a \\#(g(\"b\")) \\(c)\"#)",
                    "f ( \"a \" g ( \"b\" ) \" \\(c)\" )",
                    listOf("a ", "b", " \\(c)")
                ),
                Arguments.of(
                    "swift",
                    "f(\"\"\"\na \\(b)\n\"\"\")",
                    "f ( \"\na \" b \"\n\" )",
                    listOf("\na ", "\n")
                )
            )

        @JvmStatic
        fun formatStrings(): List<Arguments> =
            listOf(
                Arguments.of(
                    "python",
                    "print(f\"waited {time.sleep(1)} s\")",
                    "print ( f \"waited \" time . sleep ( 1 ) \" s\" )",
                    listOf("waited ", " s")
                ),
                Arguments.of(
                    "python",
                    "f\"{{a}} {b} }}{{\"",
                    "f \"{{a}} \" b \" }}{{\"",
                    listOf("{{a}} ", " }}{{")
                ),
                Arguments.of(
                    "python",
                    "f\"{x!r:>10} {y=} {z = !s:^{w}} {a != b} {c==d} {e<=g}\"",
                    "f \"\" x \" \" y \" \" z \"\" w \" \" a != b \" \" c == d \" \" e <= g \"\"",
                    listOf("", " ", " ", "", " ", " ", " ", "")
                ),
                Arguments.of(
                    "python",
                    "f\"{d[\"key\"]} {f\"{n}\"} { {'k': 1}['k'] }\"",
                    "f \"\" d [ \"key\" ] \" \" f \"\" n \"\" \" \" { \"k\" : 1 } [ \"k\" ] \"\"",
                    listOf("", "key", " ", "", "", " ", "k", "k", "")
                ),
                Arguments.of(
                    "python",
                    "f\"{a[b[0]:2]:>{w}}\"",
                    "f \"\" a [ b [ 0 ] : 2 ] \"\" w \"\"",
                    listOf("", "", "")
                ),
                Arguments.of(
                    "python",
                    "x = 1 if\"{a}\" else F'''{b}''' + br\"{c}\" + Rt'{d}' + elif_f\"{e}\"",
                    "x = 1 if \"{a}\" else F \"\" b \"\" + br \"{c}\" + Rt \"\" d \"\" + elif_f \"{e}\"",
                    listOf("{a}", "", "", "{c}", "", "", "{e}")
                ),
                Arguments.of(
                    "python",
                    "f\"\\{x} \\N{EM DASH} {y}\" + rf\"\\N{z}\" + f'\\''",
                    "f \"\\\" x \" \\N{EM DASH} \" y \"\" + rf \"\\N\" z \"\" + f \"\\'\"",
                    listOf("\\", " \\N{EM DASH} ", "", "\\N", "", "\\'")
                )
            )
    }
}
