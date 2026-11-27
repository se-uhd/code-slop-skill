package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Junit5DisabledWithoutReasonTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `reads the name of an annotation after its use-site target`() {
        val text =
            """
            class CartTest {
                @get:Disabled
                val total get() = 1

                @get:Disabled("the price service is down")
                val price get() = 2
            }
            """.trimIndent()

        val lines = Detection(root).lines(Junit5DisabledWithoutReason(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(2)
    }
}
