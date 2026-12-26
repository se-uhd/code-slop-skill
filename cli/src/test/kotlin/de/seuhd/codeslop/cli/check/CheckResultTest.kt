package de.seuhd.codeslop.cli.check

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class CheckResultTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("results")
    fun `a finding outranks a failure, and a note alone leaves the result clean`(
        name: String,
        result: CheckResult,
        exitCode: Int
    ) {
        assertThat(result.exitCode).describedAs(name).isEqualTo(exitCode)
    }

    @Test
    fun `the sum of two results keeps the findings, the failures, and the notes of both in order`() {
        val first = CheckResult(listOf(Issue("a.md", 1, "x")), listOf("f1"), listOf("n1"))
        val second = CheckResult(listOf(Issue("b.md", null, "y")), listOf("f2"), listOf("n2"))

        val sum = first + second

        assertThat(sum.issues.map { it.path }).containsExactly("a.md", "b.md")
        assertThat(sum.failures).containsExactly("f1", "f2")
        assertThat(sum.notes).containsExactly("n1", "n2")
    }

    @Test
    fun `a finding prints its line only when it has one, and its kind in brackets after the place`() {
        assertThat(Issue("a.md", 3, "x").toString()).isEqualTo("a.md:3: x")
        assertThat(Issue("commit 1234567", null, "x").toString()).isEqualTo("commit 1234567: x")
        assertThat(Issue("a.md", 3, "x", kind = "long-file").toString().split(' '))
            .containsExactly("a.md:3:", "[long-file]", "x")
        assertThat(Issue("", null, "x", kind = "advice").toString()).isEqualTo("[advice] x")
        assertThat(row("advice", "x")).isEqualTo("[advice] x")
    }

    companion object {
        @JvmStatic
        fun results(): List<Arguments> =
            listOf(
                Arguments.of("nothing", CheckResult(), 0),
                Arguments.of("a note", CheckResult(notes = listOf("enable the hooks")), 0),
                Arguments.of("a failure", CheckResult(failures = listOf("cannot read")), 2),
                Arguments.of(
                    "a finding and a failure",
                    CheckResult(listOf(Issue("a.md", 1, "x")), listOf("cannot read")),
                    1
                )
            )
    }
}
