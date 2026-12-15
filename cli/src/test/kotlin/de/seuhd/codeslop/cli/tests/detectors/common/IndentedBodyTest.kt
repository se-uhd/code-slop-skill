package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * `tests-copied-production-function` hashes the body of a Python function by its indented block, so another function in
 * the file does not change the hash.
 */
class IndentedBodyTest {
    @TempDir
    lateinit var root: Path

    private fun hash(
        text: String,
        file: String = "shop/totals.py"
    ): String? {
        Files.createDirectories(root.resolve(file).parent)
        Files.writeString(root.resolve(file), text)
        val context = ScanContext(root, Config.EMPTY, TestFiles(root, Config.EMPTY), emptyList(), listOf(file))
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
        assertThat(hash(text.replace("sum(items)", "max(items)"))).isNotEqualTo(original)
        assertThat(hash(text.replace("The rate scales it.", "The rate scales the total."))).isNotEqualTo(original)
        assertThat(hash("def total(items)\n    return 1\n")).isNull()
    }

    @Test
    fun `hashes an expression body over its indented lines in Kotlin and TypeScript`() {
        val kotlin = "fun total(x: Int) =\n    x +\n        1\nfun other() = 2\n"
        val script = "const total = (xs) =>\n  xs.length\nconst other = 1\n"
        val go = "func (c *Cart) total() int {\n\treturn 1\n}\nfunc other() int { return 2 }\n"

        assertThat(hash(kotlin, "src/main/kotlin/Totals.kt"))
            .isEqualTo(hash(kotlin.replace("= 2", "= 3"), "src/main/kotlin/Totals.kt"))
            .isNotEqualTo(hash(kotlin.replace("1\n", "2\n"), "src/main/kotlin/Totals.kt"))
        assertThat(hash(script, "src/totals.ts"))
            .isEqualTo(hash(script.replace("= 1", "= 2"), "src/totals.ts"))
            .isNotEqualTo(hash(script.replace("xs.length", "xs.size"), "src/totals.ts"))
        assertThat(hash(go, "totals.go"))
            .isEqualTo(hash(go.replace("return 2", "return 3"), "totals.go"))
            .isNotEqualTo(hash(go.replace("return 1", "return 4"), "totals.go"))
    }
}
