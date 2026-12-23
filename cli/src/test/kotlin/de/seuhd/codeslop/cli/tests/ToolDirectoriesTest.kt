package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.lang.shell.shellWord
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `fragile-test` compares the tests with the production code, not with the tools in a directory with a name
 * that starts with a dot.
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
            RepositoryScan(root).errors("fragile-test", "src/labels.test.ts", text, production)
        ).containsExactly(5)
        assertThat(TestFiles(root, Config.EMPTY).isProduction(".github/scripts/release.ts"))
            .isFalse()
    }

    @Test
    fun `an expansion of a source path matches each production script and no script of a tool directory`() {
        val paths = listOf("lib/.lock.sh", "mac/.agent.sh", "lib/x.sh", ".claude/hooks/a.sh", "src/.cache/b.sh")
        val pattern = checkNotNull(ShellLanguage.sourcePattern(shellWord($$"$REPO_DIR/$1"), "tests", "tests"))
        val production = paths.filter(TestFiles(root, Config.EMPTY)::isProduction)

        assertThat(paths.filter(pattern::matches)).containsExactlyElementsOf(production)
    }
}
