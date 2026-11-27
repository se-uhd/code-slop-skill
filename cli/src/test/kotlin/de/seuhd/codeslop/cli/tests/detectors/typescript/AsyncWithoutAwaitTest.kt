package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class AsyncWithoutAwaitTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds the await of an assertion at the first token of a module`() {
        val text = "await expect(load()).resolves.toBe(1)\nexpect(load()).resolves.toBe(1)\n"

        assertThat(Detection(root).lines(VitestAsyncWithoutAwait(), "cart.test.ts", text)).containsExactly(2)
    }
}
