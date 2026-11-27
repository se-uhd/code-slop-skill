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
        val config = Config(mapOf("tests" to mapOf("rules" to mapOf("I1b" to mapOf("min-words" to 0L)))))
        val text = "fun total() {\n    assertEquals(total, \"\")\n}\n"

        val lines = Detection(root, config).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(2)
    }
}
