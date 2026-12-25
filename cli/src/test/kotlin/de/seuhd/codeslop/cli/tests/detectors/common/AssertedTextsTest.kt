package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * The asserted texts of a TypeScript test file with template strings: a template counts once, together with the
 * templates in its interpolations, and the texts of many templates take time linear in their number.
 */
class AssertedTextsTest {
    @TempDir
    lateinit var root: Path

    private fun texts(test: String): List<String> {
        val path = "test/sum.test.ts"
        Files.createDirectories(root.resolve("src"))
        Files.writeString(root.resolve("src/sum.ts"), "export const sum = (n: number) => n + 2\n")
        val file = SourceFile(path, Languages.of(path) { test }!!, test)
        val context = ScanContext(root, Config.EMPTY, TestFiles(root, Config.EMPTY), emptyList(), listOf(path))
        return AssertedTexts.of(file, context, MIN_WORDS, spelled = false).map { it.second }
    }

    private fun case(index: Int): String =
        $$"test('case $$index', () => {\n" +
            $$"  assert.equal(sum($$index), `the sum of ${$$index} and two is not ready`)\n})\n"

    private fun nested(name: String): String =
        "test('$name', () => {\n" +
            $$"  assert.equal($$name(), `the $$name of ${user(`the user with ${id} and more`)} is not ready`)\n})\n"

    @Test
    fun `counts a template once, with the template in its interpolation, and each later template on its own`() {
        val test = nested("order") + nested("cart") + case(1)

        // code-slop: allow fragile-test the test supplies the texts
        assertThat(texts(test)).containsExactly("the order of", "the cart of", "the sum of")
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `takes the asserted texts of many template strings in time linear in their number`() {
        val rows = (0 until TEMPLATES).joinToString("") { $$"    `the sum of ${$$it} and two`,\n" }
        val test = "test('rows', () => {\n  assert.deepEqual(rows(), [\n$rows  ])\n})\n"

        val (texts, work) = withCpuTime { texts(test) }

        assertThat(texts).hasSize(TEMPLATES).containsOnly("the sum of")
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val MIN_WORDS = 3
        const val LINEAR_SECONDS = 10L
        const val TEMPLATES = 50_000
    }
}
