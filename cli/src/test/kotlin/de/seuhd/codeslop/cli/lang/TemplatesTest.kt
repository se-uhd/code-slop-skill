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

    private fun rendered(file: SourceFile): String = file.tokens.render(file.tokens.indices)

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("templates", "scriptTemplates")
    fun `the code of a template is code, and each literal part of it is a string`(
        language: String,
        text: String,
        tokens: String,
        parts: List<String>
    ) {
        val file = file(language, text)

        assertThat(rendered(file)).isEqualTo(tokens)
        assertThat(strings(file)).isEqualTo(parts)
    }

    @Test
    fun `the code shows the interpolation, and blanks the literal parts and the delimiters`() {
        val kotlin = file("kotlin", "f(\"a \${g(1)} b\")")
        val swift = file("swift", "f(\"a \\(g(1)) b\")")

        assertThat(kotlin.code).isEqualTo("f(\"    g(1)   \")")
        assertThat(swift.code).isEqualTo("f(\"    g(1)   \")")
    }

    @Test
    fun `a template keeps the comments of its interpolation apart from its text`() {
        val file = file("kotlin", "f(\"a \${g(/* one */ 1)} // b\") // two\n")

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("/* one */", "// two")
        assertThat(rendered(file)).isEqualTo("f ( \"a \" g ( 1 ) \" // b\" )")
    }

    @Test
    fun `a template that the text ends in keeps the code of its interpolation`() {
        assertThat(rendered(file("kotlin", "f(\"a \${g(1"))).isEqualTo("f ( \"a \" g ( 1")
        assertThat(rendered(file("kotlin", "f(\"a \$bc"))).isEqualTo("f ( \"a \" bc")
        assertThat(rendered(file("typescript", "f(`a \${g(1)}"))).isEqualTo("f ( \"a \" g ( 1 ) \"\"")
    }

    @Test
    fun `a template in a JSX element that is no element is read once`() {
        val file = file("typescript", "const f = <T,>(v: T) => `a \${v}`;\nconst g = <div title={`b \${w}`}\n", "a.tsx")

        assertThat(rendered(file)).contains("\"a \" v \"\"", "\"b \" w \"\"")
        assertThat(strings(file)).containsExactly("a ", "", "b ", "")
    }

    @Test
    fun `the literal of a part of a template spans the template, and its text is the text as written`() {
        val file = file("kotlin", "f(\"a \${g(\"b \${c}\")} d\", \"e\")")
        val tokens = file.tokens
        val first = tokens.indexAt(file.text.indexOf('"'))
        val literal = tokens.literals.of(first)

        assertThat(tokens.literals.text(literal)).isEqualTo("a \${g(\"b \${c}\")} d")
        assertThat(tokens.literals.of(literal.last)).isEqualTo(literal)
        assertThat(tokens.literals.among(tokens.indices).map { tokens.literals.text(it) })
            .containsExactly("a \${g(\"b \${c}\")} d", "e")
        assertThat(literal in tokens.literals).isTrue()
        assertThat(literal.first..literal.last - 1 in tokens.literals).isFalse()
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
    fun `a shell string shows its command substitutions as code, and keeps its expansions of variables as text`() {
        val file = file("shell", ": \"a \$(sleep 1) b `date` c \${x:-'d'} \$((1 + 2))\"\n")

        assertThat(file.code).contains("\$(sleep 1)", "`date`", "\$((1 + 2))").doesNotContain("x:-")
        assertThat(strings(file)).containsExactly("a ", " b ", " c \${x:-'d'} ", "")
        assertThat(ShellCommands(file).commands(1).map { it.text }).containsExactly(file.text.trim())
    }

    @Test
    fun `a shell substitution in a string holds strings and comments of its own`() {
        val file = file("shell", "x=\"\$(echo \")\" # one\n)\" # two\n")

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("# one", "# two")
        assertThat(strings(file)).containsExactly("", ")", "")
    }

    companion object {
        @JvmStatic
        fun templates(): List<Arguments> =
            listOf(
                Arguments.of(
                    "kotlin",
                    "println(\"waited \${Thread.sleep(100)} ms\")",
                    "println ( \"waited \" Thread . sleep ( 100 ) \" ms\" )",
                    listOf("waited ", " ms")
                ),
                Arguments.of(
                    "kotlin",
                    "f(\"a \${g(\"b \${h(1)} c\")} d\")",
                    "f ( \"a \" g ( \"b \" h ( 1 ) \" c\" ) \" d\" )",
                    listOf("a ", "b ", " c", " d")
                ),
                Arguments.of(
                    "kotlin",
                    "f(\"\${xs.map { \"\${it}\" }}\")",
                    "f ( \"\" xs . map { \"\" it \"\" } \"\" )",
                    listOf("", "", "", "")
                ),
                Arguments.of(
                    "kotlin",
                    "f(\"at most \$MAX_NOTE, \$a\$b\")",
                    "f ( \"at most \" MAX_NOTE \", \" a \"\" b \"\" )",
                    listOf("at most ", ", ", "", "")
                ),
                Arguments.of(
                    "kotlin",
                    "f(\"\\\$x \$1 \$ \$_y\")",
                    "f ( \"\\\$x \$1 \$ \" _y \"\" )",
                    listOf("\\\$x \$1 \$ ", "")
                ),
                Arguments.of(
                    "kotlin",
                    "f(\"\"\"a \${g(1)} \$b\"\"\"\"\")",
                    "f ( \"a \" g ( 1 ) \" \" b \"\"\"\" )",
                    listOf("a ", " ", "\"\"")
                )
            )

        @JvmStatic
        fun scriptTemplates(): List<Arguments> =
            listOf(
                Arguments.of(
                    "typescript",
                    "f(`\${await page.waitForTimeout(1000)}`)",
                    "f ( \"\" await page . waitForTimeout ( 1000 ) \"\" )",
                    listOf("", "")
                ),
                Arguments.of(
                    "typescript",
                    "f(`a \${`b \${c}`} \\\${d} \${ {e: 1}.e }`)",
                    "f ( \"a \" \"b \" c \"\" \" \\\${d} \" { e : 1 } . e \"\" )",
                    listOf("a ", "b ", "", " \\\${d} ", "")
                ),
                Arguments.of(
                    "typescript",
                    "f(String.raw`a \${b}`)",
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
    }
}
