package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GoTimingFieldTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `knows a variable of a var block after a call on an earlier line of the block`() {
        val text =
            """
            var (
                client = newClient()
                defaultTimeout = time.Second
            )

            func TestCart(t *testing.T) {
                shop.requestTimeout = time.Millisecond
            }
            """.trimIndent()

        assertThat(Detection(root).lines(GoTimingField(), "cart_test.go", text)).containsExactly(7)
    }
}
