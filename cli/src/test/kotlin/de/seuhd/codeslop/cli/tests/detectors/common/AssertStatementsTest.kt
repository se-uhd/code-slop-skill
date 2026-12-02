package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The conditions of the `assert` statements of Python, each up to the comma before its message. */
class AssertStatementsTest {
    private fun conditions(
        path: String,
        text: String
    ): List<String> {
        val file = SourceFile(path, Languages.of(path) { text }!!, text)
        return AssertStatements.conditions(file).map { file.tokens.render(it) }
    }

    @Test
    fun `reads each condition up to the comma of its message, not a comma in brackets`() {
        val text = "assert a == \"x\", \"m\"\nassert f(b, c)\nassert \"s\"\nx = \"y\"\nassert d\nassert"

        assertThat(conditions("tests/test_a.py", text))
            .containsExactly("a == \"x\"", "f ( b , c )", "\"s\"", "d")
    }

    @Test
    fun `reads no condition in a language whose assert is a function`() {
        assertThat(conditions("src/test/kotlin/ATest.kt", "assert(ok) { \"the message\" }\n")).isEmpty()
    }
}
