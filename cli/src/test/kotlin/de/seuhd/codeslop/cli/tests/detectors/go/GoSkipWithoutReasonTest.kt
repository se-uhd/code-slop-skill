package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GoSkipWithoutReasonTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds a skip without a reason only on a receiver, not in a function of the package named Skip`() {
        val text =
            """
            func TestCart(t *testing.T) {
                Skip("")
                t.Skip("")
                t.Skip("the database is not set up")
            }
            """.trimIndent()

        assertThat(Detection(root).lines(GoSkipWithoutReason(), "cart_test.go", text)).containsExactly(3)
    }
}
