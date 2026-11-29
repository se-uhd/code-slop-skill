package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** T6c hashes the body of a Python function by its indented block, so another function of the file changes nothing. */
class IndentedBodyTest {
    @TempDir
    lateinit var root: Path

    private fun hash(text: String): String? {
        val file = "shop/totals.py"
        Files.createDirectories(root.resolve(file).parent)
        Files.writeString(root.resolve(file), text)
        val context = ScanContext(root, Config.EMPTY, TestFiles(Config.EMPTY), emptyList(), listOf(file))
        return Follows.hash(context, file, "total")
    }

    private val text =
        """
        def total(items: list[int],
                  rate: float = 1.0) -> int:
            ""${'"'}Return the total.

        The rate scales it.""${'"'}

            return sum(items)


        def other(items):
            x = 1
            return x
        """.trimIndent()

    @Test
    fun `hashes the indented body of the function and nothing after it`() {
        val original = hash(text)

        assertThat(original).hasSize(12)
        assertThat(hash(text.replace("x = 1", "x = 2"))).isEqualTo(original)
        assertThat(hash(text.replace("return sum(items)", "return sum(items) + 1"))).isNotEqualTo(original)
        assertThat(hash(text.replace("The rate scales it.", "The rate scales the total."))).isNotEqualTo(original)
        assertThat(hash("def total(items)\n    return 1\n")).isNull()
    }
}
