package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class PlaywrightRetryTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `reads the value of retries up to the next option, not the numbers of the options after it`() {
        val text =
            """
            export default defineConfig({
              retries: 0,
              workers: 4,
              use: { trace: "on" },
            })
            const ci = { retries: process.env.CI ? 2 : 0, timeout: 0 }
            """.trimIndent()

        assertThat(Detection(root).lines(PlaywrightRetry(), "playwright.config.ts", text)).containsExactly(6)
    }
}
