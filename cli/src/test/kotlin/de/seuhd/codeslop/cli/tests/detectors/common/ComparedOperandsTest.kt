package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * An operand of `==` ends at the end of its statement, so `repeats-production-text` does not read the statements around
 * a comparison.
 */
class ComparedOperandsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `ends an operand of a Python comparison at the line break and at and`() {
        val production = mapOf("shop/words.py" to "def count(text):\n    return 4\n\nEMPTY = \"the order is empty\"\n")
        val text =
            """
            from shop.words import count


            def test_counts_the_words():
                out = count("the order is empty")
                assert out == 4


            def test_names_the_empty_order():
                message = describe()
                assert message == "the order is empty" and len(message) > 0
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "tests/test_words.py", text, production)).containsExactly(11)
    }

    @Test
    fun `ends an operand in a block of Kotlin at the line break and keeps one over lines in parentheses`() {
        val production =
            mapOf("src/main/kotlin/Shop.kt" to "val empty = \"the order is empty\"\nval new = \"the order is new\"\n")
        val text =
            """
            @Test
            fun counts() {
                val ok = run {
                    log("the order is new")
                    out == 4
                }
                assertTrue(
                    message() ==
                        "the order is empty"
                )
            }
            """.trimIndent()

        assertThat(
            scan.errors("repeats-production-text", "src/test/kotlin/ShopTest.kt", text, production)
        ).containsExactly(9)
    }
}
