package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ProseInAssertionTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `counts an empty string at the end of an assertion as a text when min-words is 0`() {
        val config =
            Config(
                mapOf("tests" to mapOf("rules" to mapOf("compares-incidental-prose" to mapOf("min-words" to 0L))))
            )
        val text = "fun total() {\n    assertEquals(total, \"\")\n}\n"

        val lines = Detection(root, config).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(2)
    }

    @Test
    fun `counts each empty string that a test of Go compares when min-words is 0, as no input of the next one`() {
        val config =
            Config(
                mapOf("tests" to mapOf("rules" to mapOf("compares-incidental-prose" to mapOf("min-words" to 0L))))
            )
        val text =
            """
            package server

            func TestNames(t *testing.T) {
            	if got := name(); got != "" {
            		t.Errorf("%q", got)
            	}
            	if got := title(); got != "" {
            		t.Errorf("%q", got)
            	}
            }
            """.trimIndent()

        val lines = Detection(root, config).lines(ProseInAssertion(), "server/names_test.go", text)

        assertThat(lines).containsExactly(4, 7)
    }

    @Test
    fun `takes the operand of a comparison only up to the bracket that opens before it, so the local value counts`() {
        val text =
            "fun total() {\n    val label = \"the price of the cart in euro\"\n    assertTrue(label == \"x\")\n}\n"

        assertThat(Detection(root).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)).containsExactly(2)
    }

    @Test
    fun `takes a text that a comparison holds left of an operand in parentheses`() {
        val text = "fun total() {\n    if (\"the price of the cart in euro\" == (label)) fail()\n}\n"

        assertThat(Detection(root).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)).containsExactly(2)
    }
}
