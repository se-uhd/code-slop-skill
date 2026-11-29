package de.seuhd.codeslop.cli.tests.detectors.common

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AssertionSignaturesTest {
    private val arguments = listOf(0..0, 1..1, 2..2)
    private val lambda = 5..6

    @Test
    fun `a signature gives the arguments at its values, and the lambda only in the form of its block`() {
        val signature = AssertionSignature("value other value", block = "")

        assertThat(signature.values(arguments, null)).containsExactly(0..0, 2..2)
        assertThat(signature.values(arguments, lambda)).containsExactly(lambda)
        assertThat(AssertionSignature("value").values(arguments, lambda)).containsExactly(0..0)
        assertThat(AssertionSignature("").values(arguments, null)).isEmpty()
    }

    @Test
    fun `a name that no framework declares compares its first two arguments and its lambda`() {
        val helper = AssertionSignatures.of("kotlin", "assertCart", testify = false)

        assertThat(helper.values(arguments, lambda)).containsExactly(0..0, 1..1, lambda)
        assertThat(AssertionSignatures.of("go", "EqualErrorf", testify = true).values(arguments, null))
            .containsExactly(0..0, 1..1)
        assertThat(AssertionSignatures.of("go", "Truef", testify = true).values(arguments, null)).containsExactly(0..0)
    }
}
