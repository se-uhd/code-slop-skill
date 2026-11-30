package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class JvmSourceTextTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `takes a path of the production source in a call that reads, not in an assertion`() {
        val text =
            """
            assertThat(report.path).isEqualTo("src/main/kotlin/Cart.kt")
            val source = File("src/main/kotlin/Cart.kt").readText()
            """.trimIndent()

        assertThat(Detection(root).lines(JvmSourceText(), "src/test/kotlin/CartTest.kt", text)).containsExactly(2)
    }
}
