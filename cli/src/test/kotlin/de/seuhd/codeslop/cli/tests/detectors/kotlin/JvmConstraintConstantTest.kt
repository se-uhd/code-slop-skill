package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class JvmConstraintConstantTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds a constant of a companion object after a nested class without a body`() {
        val production =
            mapOf(
                "src/main/kotlin/Cart.kt" to
                    """
                    package shop

                    class Cart {
                        data class Item(val id: Int)
                        companion object {
                            const val MIN_ITEMS = 1
                        }
                    }

                    class Order {
                        data class Line(val id: Int)
                        public companion object {
                            const val MAX_LINES = 9
                        }
                    }
                    """.trimIndent()
            )
        val text = "package shop\n\nval few = Cart.MIN_ITEMS - 1\nval many = Order.MAX_LINES + 1\n"

        val lines = Detection(root).lines(JvmConstraintConstant(), "src/test/kotlin/CartTest.kt", text, production)

        assertThat(lines).containsExactly(3, 4)
    }

    @Test
    fun `keeps the body of a class whose header holds a modifier, such as an internal constructor`() {
        val production =
            mapOf(
                "src/main/kotlin/Cart.kt" to
                    "package shop\n\nclass Cart internal constructor(val items: List<Int>) {\n" +
                    "    companion object {\n        const val MAX_ITEMS = 5\n    }\n}\n"
            )
        val text = "package shop\n\nval many = Cart.MAX_ITEMS + 1\n"

        val lines = Detection(root).lines(JvmConstraintConstant(), "src/test/kotlin/CartTest.kt", text, production)

        assertThat(lines).containsExactly(3)
    }
}
