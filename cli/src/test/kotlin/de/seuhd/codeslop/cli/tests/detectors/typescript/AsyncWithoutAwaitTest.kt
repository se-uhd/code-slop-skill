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

    @Test
    fun `an async function that runs at once counts only for the assertions inside it`() {
        val text =
            """
            expect(total()).toBe(1);
            (async () => {
              await load();
            })();
            expect(total()).toBe(2);
            """.trimIndent()

        assertThat(Detection(root).lines(VitestAsyncWithoutAwait(), "cart.test.ts", text)).isEmpty()
    }

    @Test
    fun `the findings of an async function that runs at once and of an assertion come in the order of their lines`() {
        val text =
            """
            (async () => {
              expect(total()).toBe(1);
            })();
            expect(load()).resolves.toBe(1);
            """.trimIndent()

        assertThat(Detection(root).lines(VitestAsyncWithoutAwait(), "cart.test.ts", text)).containsExactly(1, 4)
    }
}
