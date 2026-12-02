package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.python.PythonLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** A statement ends at `;` or at a line break that no bracket and no operator continues. */
class StatementsTest {
    private fun kotlin(text: String) = SourceFile("A.kt", KotlinLanguage(), text).tokens

    private fun ends(text: String): List<String> {
        val tokens = kotlin(text)
        return generateSequence(0) { start ->
            val end = tokens.statementEnd(start)
            (if (tokens.isSymbol(end + 1, ";")) end + 2 else end + 1).takeIf { it < tokens.size }
        }.map { start -> tokens.render(start..tokens.statementEnd(start)) }.toList()
    }

    @Test
    fun `ends a statement at a line break, at a semicolon, and keeps a continued line`() {
        val text = "a = b\nc(\n  d\n)\ne ==\n  f\ng\n  .h()\ni; j\nk ?: l\n  ?: m\n"

        assertThat(ends(text)).containsExactly("a = b", "c ( d )", "e == f", "g . h ( )", "i", "j", "k ?: l ?: m")
    }

    @Test
    fun `takes a string whose text is an operator for no operator`() {
        assertThat(ends("a = \",\"\nb = \".\"\n\".\"\n")).containsExactly("a = \",\"", "b = \".\"", "\".\"")
    }

    @Test
    fun `ends a statement at its limit and keeps a block with else on the line of its brace`() {
        val tokens = kotlin("if (a) {\n  b\n} else {\n  c\n}\nd")

        assertThat(tokens.render(0..tokens.statementEnd(0))).endsWith("else { c }")
        assertThat(tokens.statementEnd(0, 2)).isEqualTo(2)
        assertThat(tokens.continues(0, 1)).isTrue()
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "a = b\\nif (c(x)) d | if (",
            "y = 1; z = f(x) | z = f (",
            "{\\n  a = b +\\n    x\\n} | a = b + x",
            "while (a) {\\n  b(x)\\n} | b (",
            "f { g(x) } | g (",
            "x | x"
        ]
    )
    fun `finds the statement before a token from the brackets around it back to its start`(
        text: String,
        statement: String
    ) {
        val tokens = kotlin(text.replace("\\n", "\n"))
        val before = tokens.statementBefore(tokens.indices.last { tokens.isWord(it, "x") }).toList()

        assertThat(tokens.render(before.last()..before.first())).isEqualTo(statement)
    }

    @Test
    fun `finds the test of a shell loop as the statement before a substitution in it`() {
        val tokens = SourceFile("a.sh", ShellLanguage(), "while [ \"$(date +%s)\" -lt 3 ]; do\n  :\ndone").tokens
        val before = tokens.statementBefore(tokens.indices.first { tokens.isWord(it, "date") }).toList()

        assertThat(tokens.render(before.last()..before.first())).isEqualTo("while [")
    }

    @Test
    fun `finds the strings that are statements of their own, also after a prefix and a semicolon`() {
        val text =
            "\"\"\"Module.\"\"\"\nx = 1\nr'''Raw.'''\ny = (\n    \"in\"\n)\nz = 2; \"after\"\n\"a\" \"b\"\n" +
                "w = \\\n    \"tail\"\n"
        val file = SourceFile("a.py", PythonLanguage(), text)

        assertThat(file.documentation.map { text.substring(it.range) }).containsExactly("Module.", "Raw.", "after")
    }
}
