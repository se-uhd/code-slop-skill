package de.seuhd.codeslop.cli.check

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class CheckResultTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("results")
    fun `a violation outranks a failure, and a note alone leaves the result clean`(
        name: String,
        result: CheckResult,
        exitCode: Int
    ) {
        assertThat(result.exitCode).describedAs(name).isEqualTo(exitCode)
    }

    @Test
    fun `the sum of two results keeps the violations, the failures, and the notes of both in order`() {
        val first = CheckResult(listOf(Violation("a.md", 1, "x")), listOf("f1"), listOf("n1"))
        val second = CheckResult(listOf(Violation("b.md", null, "y")), listOf("f2"), listOf("n2"))

        val sum = first + second

        assertThat(sum.violations.map { it.path }).containsExactly("a.md", "b.md")
        assertThat(sum.failures).containsExactly("f1", "f2")
        assertThat(sum.notes).containsExactly("n1", "n2")
    }

    @Test
    fun `a violation prints its line only when it has one`() {
        assertThat(Violation("a.md", 3, "x").toString()).isEqualTo("a.md:3: x")
        assertThat(Violation("commit 1234567", null, "x").toString()).isEqualTo("commit 1234567: x")
    }

    companion object {
        @JvmStatic
        fun results(): List<Arguments> =
            listOf(
                Arguments.of("nothing", CheckResult(), 0),
                Arguments.of("a note", CheckResult(notes = listOf("enable the hooks")), 0),
                Arguments.of("a failure", CheckResult(failures = listOf("cannot read")), 1),
                Arguments.of(
                    "a violation and a failure",
                    CheckResult(listOf(Violation("a.md", 1, "x")), listOf("cannot read")),
                    2
                )
            )
    }
}
