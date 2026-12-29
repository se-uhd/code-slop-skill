package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The parts of a compared text that remain when the literals of its test supply the rest. */
class SuppliedPartsTest {
    @TempDir
    lateinit var root: Path

    private fun compared(
        test: String,
        production: String
    ): List<String> {
        val path = "test/a.test.ts"
        Files.createDirectories(root.resolve("src"))
        Files.writeString(root.resolve("src/a.ts"), "export const a = '$production'\n")
        val file = SourceFile(path, Languages.of(path) { test }!!, test)
        val testFiles = TestFiles(root, Config.EMPTY)
        val context = ScanContext(root, Config.EMPTY, testFiles, emptyList(), listOf(path, "src/a.ts"))
        return AssertedTexts.of(file, context).map { it.second }
    }

    @Test
    fun `leaves out a run of three words that a literal before the check holds, and keeps a run of two`() {
        val test =
            "test('a', () => {\n  run('Error: the key sk-1 is invalid')\n" +
                "  assert.equal(out(), 'Error: the key [redacted] is invalid')\n})\n"

        assertThat(compared(test, "the value [redacted] is invalid")).containsExactly("[redacted] is invalid")
    }

    @Test
    fun `keeps a text that a literal after the check holds, and the text as written when nothing is supplied`() {
        val after = "test('a', () => {\n  assert.equal(out(), 'the cart is empty')\n  run('the cart is empty')\n})\n"
        val escaped = "test('a', () => {\n  assert.equal(out(), 'here is one line\\ntwo lines')\n})\n"

        assertThat(compared(after, "the cart is empty")).containsExactly("the cart is empty")
        assertThat(compared(escaped, "here is one line")).containsExactly("here is one line\\ntwo lines")
    }

    @Test
    fun `keeps a run that the production code spells out, and a local variable that the check compares`() {
        val test =
            "test('a', () => {\n  run('the channel is archived again')\n" +
                "  assert.equal(out(), 'the channel is archived now')\n})\n"
        val local = "test('b', () => {\n  const expected = 'the cart is empty'\n  assert.equal(out(), expected)\n})\n"

        assertThat(compared(test, "the channel is archived")).containsExactly("the channel is archived now")
        assertThat(compared(local, "the cart is empty")).containsExactly("the cart is empty")
    }
}
