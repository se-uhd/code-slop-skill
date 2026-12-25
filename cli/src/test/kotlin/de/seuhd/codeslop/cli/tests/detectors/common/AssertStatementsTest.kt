package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The conditions of Python `assert` statements, each up to the comma before the message. */
class AssertStatementsTest {
    private fun conditions(
        path: String,
        text: String
    ): List<List<String>> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        return AssertStatements.conditions(file).map { range -> range.map { file.tokens.render(it..it) } }
    }

    @Test
    fun `reads each condition up to the comma of its message, not a comma in brackets`() {
        val text = "assert a == \"x\", \"m\"\nassert f(b, c)\nassert \"s\"\nx = \"y\"\nassert d\nassert"

        assertThat(conditions("tests/test_a.py", text)).containsExactly(
            listOf("a", "==", "\"x\""),
            listOf("f", "(", "b", ",", "c", ")"),
            listOf("\"s\""),
            listOf("d")
        )
    }

    @Test
    fun `does not read a condition in a language whose assert is a function`() {
        assertThat(conditions("src/test/kotlin/ATest.kt", "assert(ok) { \"the message\" }\n")).isEmpty()
    }
}
