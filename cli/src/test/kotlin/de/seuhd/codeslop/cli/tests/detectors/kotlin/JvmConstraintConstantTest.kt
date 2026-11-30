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

    private val limits =
        mapOf("src/main/kotlin/Limits.kt" to "package shop\n\nobject Limits {\n    const val MAX_CUPS = 3\n}\n")

    private fun lines(text: String) =
        Detection(root).lines(JvmConstraintConstant(), "src/test/kotlin/CupsTest.kt", text, limits)

    @Test
    fun `takes the body of an extension that starts on the line after its return type`() {
        val text =
            """
            package shop

            fun Limits.over(): Int
                = MAX_CUPS + 1
            fun Limits.above(): Int
            {
                return MAX_CUPS + 1
            }
            """.trimIndent()

        assertThat(lines(text)).containsExactly(4, 7)
    }

    @Test
    fun `an extension without a body gives its receiver to no declaration after it`() {
        val text =
            """
            package shop

            abstract class Base {
                abstract fun Limits.check()
                val cups = MAX_CUPS + 1
            }
            """.trimIndent()

        assertThat(lines(text)).isEmpty()
    }

    @Test
    fun `the body of an extension starts after a parameter list over several lines`() {
        val text =
            """
            package shop

            fun Limits.over(
                cups: Int
            ) = MAX_CUPS + cups
            """.trimIndent()

        assertThat(lines(text)).containsExactly(5)
    }

    @Test
    fun `an expression body ends at its line, after a bracket that a later line closes`() {
        val text =
            """
            package shop

            object Probe {
                fun Limits.few() = listOf(1,
                    MAX_CUPS)
                fun Limits.many() = 2
                init { println(MAX_CUPS) }
            }
            """.trimIndent()

        assertThat(lines(text)).containsExactly(5)
    }
}
