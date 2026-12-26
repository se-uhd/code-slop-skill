package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UndocumentedFunctionParameterTest {
    private val rule = UndocumentedFunctionParameter(Config.empty)

    @Test
    fun `UndocumentedFunctionParameter reports each parameter of a public function without @param`() {
        val code =
            """
            /** Adds two numbers. */
            fun add(a: Int, b: Int) = a + b
            """.trimIndent()
        assertEquals(listOf("a", "b"), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedFunctionParameter reports a parameter that only an @property tag documents`() {
        val code =
            """
            /**
             * Adds.
             *
             * @property a the first number
             * @param b the second number
             */
            fun add(a: Int, b: Int) = a + b
            """.trimIndent()
        assertEquals(listOf("a"), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedFunctionParameter skips the parameters of private, override, local, and undocumented functions`() {
        val code =
            """
            /** A calculator. */
            interface Calculator {
                /**
                 * Adds.
                 *
                 * @param a the first number
                 * @param b the second number
                 */
                fun add(a: Int, b: Int): Int
            }

            /** A simple calculator. */
            class Simple : Calculator {
                init {
                    /** Doubles. */
                    fun twice(x: Int) = 2 * x
                    println(twice(1))
                }

                /** Adds two numbers. */
                override fun add(a: Int, b: Int): Int = a - negate(b)

                /** Negates. */
                private fun negate(x: Int) = -x

                fun undocumented(x: Int) = x
            }
            """.trimIndent()
        assertEquals(emptyList<String?>(), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedFunctionParameter finds an @param tag after a code span and in a KDoc of one line`() {
        val withoutDescription =
            """
            /**
             * @param target `CLAUDE.md` or `AGENTS.md`
             * @param text the content of the file
             */
            fun render(target: String, text: String) = text
            """.trimIndent()
        val withDescription =
            """
            /**
             * Renders the file.
             *
             * @param target `CLAUDE.md` or `AGENTS.md`
             * @param text the content of the file
             */
            fun render(target: String, text: String) = text
            """.trimIndent()
        val oneLine = "/** @param text the content of the file */\nfun render(text: String) = text"
        assertEquals(emptyList<String>(), rule.reportedNames(withoutDescription))
        assertEquals(emptyList<String>(), rule.reportedNames(withDescription))
        assertEquals(emptyList<String>(), rule.reportedNames(oneLine))
    }

    @Test
    fun `UndocumentedFunctionParameter reads a parameter name in brackets or backticks and not of another tag`() {
        val code =
            """
            /**
             * Adds.
             *
             * @param [a] the first number
             * @param `b` the second number
             * @throws c when it overflows
             */
            fun add(a: Int, b: Int, c: Int) = a + b + c
            """.trimIndent()
        assertEquals(listOf("c"), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedFunctionParameter does not report a parameter of an internal or protected function`() {
        val code =
            """
            /** A base. */
            open class Base {
                /** Adds. */
                internal fun add(a: Int) = a

                /** Subtracts. */
                protected fun subtract(a: Int) = -a
            }
            """.trimIndent()
        assertEquals(emptyList<String?>(), rule.reportedNames(code))
    }
}
