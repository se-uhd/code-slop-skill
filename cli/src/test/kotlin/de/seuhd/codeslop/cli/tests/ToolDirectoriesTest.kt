package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` compares the tests with the production code, not with the tools in a directory whose name
 * starts with a dot.
 */
class ToolDirectoriesTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `leaves the fake server of a tool directory out of the production texts`() {
        val production =
            mapOf(
                ".cursor/fake-server.ts" to "export const title = 'Widgets squeak on all Mondays'\n",
                "src/labels.ts" to "export const empty = 'You have no active items'\n"
            )
        val text =
            """
            import { expect, test } from 'vitest'

            test('shows the items', () => {
              expect(title()).toBe('Widgets squeak on all Mondays')
              expect(empty()).toBe('You have no active items')
            })
            """.trimIndent()

        assertThat(
            RepositoryScan(root).errors("repeats-production-text", "src/labels.test.ts", text, production)
        ).containsExactly(5)
        assertThat(TestFiles(root, Config.EMPTY).isProduction(".github/scripts/release.ts"))
            .isFalse()
    }
}
