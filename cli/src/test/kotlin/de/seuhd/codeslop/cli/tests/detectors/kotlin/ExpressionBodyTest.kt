package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `neverfail-test` decides the type of an expression body from its last call, as JUnit, kotlin.test, and
 * AssertJ document it.
 */
class ExpressionBodyTest {
    @TempDir
    lateinit var root: Path

    private val path = "src/test/kotlin/OrderTest.kt"

    private val scan by lazy { RepositoryScan(root, detectors = listOf(Junit5RejectedTest(), Junit5UnknownReturn())) }

    @Test
    fun `takes an assertion that returns Unit, also as the last statement of a scope function, for a test that runs`() {
        val text =
            """
            import kotlin.test.assertEquals
            import kotlin.test.assertTrue
            import org.junit.jupiter.api.Test

            class OrderTest {
                @Test
                fun equalsReturnsUnit() = assertEquals(3, 1 + 2)

                @Test
                fun trueReturnsUnit() = assertTrue(listOf(1).isNotEmpty())

                @Test
                fun hashes() = with(factory) {
                    val hash = sha1()
                    assertEquals("a", hash)
                }

                @Test
                fun blocks() = runBlocking {
                    assertEquals(1, load()); assertTrue(ready())
                }

                @Test
                fun assigns() = run { total = 3 }

                @Test
                fun empty() = lock.withLock { }

                @Test
                fun ends() = Unit
            }
            """.trimIndent()

        assertThat(scan.errors("neverfail-test", path, text)).isEmpty()
        assertThat(scan.candidates("neverfail-test", path, text)).isEmpty()
    }

    @Test
    fun `reports an expression body that returns a value, also as the last statement of a lambda`() {
        val text =
            $$"""
            import org.assertj.core.api.Assertions.assertThat
            import kotlin.test.assertNotNull
            import org.junit.jupiter.api.Test
            import org.junit.jupiter.api.assertThrows

            class OrderTest {
                @Test
                fun chain() = assertThat(total()).isEqualTo(3)

                @Test
                fun throws() = assertThrows<IllegalStateException> { order(-1) }

                @Test
                fun notNull() = assertNotNull(load())

                @Test
                fun blocks() = runBlocking { order -> assertThat(order.total()).isEqualTo(1) }

                @Test
                fun typed() = runBlocking<Int> { 3 }

                @Test
                fun number() = 42

                @Test
                fun text() = "a ${total()} b"

                @Test
                fun caught() = runCatching { order(-1) }
            }
            """.trimIndent()

        assertThat(scan.errors("neverfail-test", path, text)).containsExactly(8, 11, 14, 17, 20, 23, 26, 29)
        assertThat(scan.candidates("neverfail-test", path, text)).isEmpty()
    }

    @Test
    fun `leaves an expression body of an unknown type to a candidate`() {
        val text =
            """
            import org.junit.jupiter.api.Assertions
            import org.junit.jupiter.api.Test

            class OrderTest {
                @Test
                fun helper() = checkTotal(3)

                @Test
                fun locked() = lock.withLock { assertElapsed(1000.0, start) }

                @Test
                fun javaNotNull() = Assertions.assertNotNull(load())

                @Test
                fun anyNotNull() = assertNotNull(load())

                @Test
                fun property() = order.total

                @Test
                fun compares() = total() == 3
            }
            """.trimIndent()

        assertThat(scan.errors("neverfail-test", path, text)).isEmpty()
        assertThat(scan.candidates("neverfail-test", path, text)).containsExactly(6, 9, 15, 18, 21)
    }
}
