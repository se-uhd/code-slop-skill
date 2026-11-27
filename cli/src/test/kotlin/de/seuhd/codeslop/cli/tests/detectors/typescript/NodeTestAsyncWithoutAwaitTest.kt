package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class NodeTestAsyncWithoutAwaitTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds the await of a statement over several lines, and only of the statement of the assertion`() {
        val text =
            """
            test("loads", async (t) => {
              await Promise.all([
                assert.rejects(load(1)),
              ]);
              if (await ready()) assert.rejects(load(2));
              assert.rejects(load(3));
              t.after(() => assert.rejects(load(4)));
            });
            """.trimIndent()

        assertThat(Detection(root).lines(NodeTestAsyncWithoutAwait(), "cart.test.ts", text)).containsExactly(5, 6)
    }
}
