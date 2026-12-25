package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import java.time.Duration

/** The assertions of AssertJ whose chain has a scope function, or which the test passes on, and their weak checks. */
class AssertjLambdasTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String
    ) = Detection(root)
        .lines(detector, "src/test/kotlin/CartTest.kt", "import org.assertj.core.api.Assertions.*\n$text")
        .map { it - 1 }

    @Test
    fun `finds an assertion that a lambda never uses, or only prints`() {
        val text =
            """
            assertThat(cart).also { println(it) }
            assertThat(cart).also { a -> print(a) }
            assertThat(cart).let<Cart, Unit> { logger.info("checked") }
            assertThat(cart).also { other.let { a -> a.isEqualTo(cart) } }
            assertThat(cart).also { println(it) }; it.isEqualTo(other)
            assertThat(cart).apply { logger?.info("checked") }
            assertThat(cart).run { if (paid) { cart.pay() } else { cart.close() } }
            assertThat(cart).run { for (item in items) { while (open) { item.pay() } } }
            assertThat(cart).run { when (kind) { CASH -> cart.close() } }
            assertThat(cart).run { try { cart.pay() } catch (e: CartException) { do { e.log() } while (open) } }
            assertThat(cart).run { try { cart.pay() } finally { cart.close() } }
            assertThat(cart).run { carts.forEach { it.pay() } }
            assertThat(cart).run { log.debug(Cart::class.simpleName) }
            assertThat(body as Map<String, Any>)
            assertThat(cart).also { a -> println(carts.count { it.isPaid }) }
            assertThat(cart).also({ println(it) })
            assertThat(cart).also(block = { println(it) })
            assertThat(cart).also(check@{ println(it) })
            assertThat(cart).also check@{ println(it) }
            assertThat(cart).javaClass
            """.trimIndent()

        assertThat(lines(AssertjAssertionWithoutCheck(), text)).isEqualTo((1..20).toList())
    }

    @Test
    fun `leaves out an assertion that a lambda uses, also through a named parameter or the receiver`() {
        val text =
            """
            assertThat(cart)
            assertThat(cart).let { it.isNotNull }
            assertThat(cart).let { verify(it) }
            assertThat(cart).let(::verify)
            assertThat(cart).let { a -> a.isEqualTo(other) }
            assertThat(cart).let { a: ObjectAssert<Cart> -> verify(a) }
            assertThat(cart).let { object : Check { override fun run() { it.isEqualTo(other) } } }
            assertThat(cart).also { println(it); println(it.isEqualTo(other)) }
            assertThat(cart).isEqualTo(other).also { println(it) }
            assertThat(cart).run { isNotNull }
            assertThat(cart).run { verifier.check(this) }
            assertThat(cart).run { extracting<String> { it.id }.isEqualTo("3") }
            assertThat(cart).run { extracting { it.id }.isEqualTo(3) }
            assertThatThrownBy { pay() }.run { rootCause.hasMessage("negative") }
            assertThatThrownBy { pay() }.run { cause.hasMessage("negative") }
            assertThat(cart).run { `is`(paid) }
            assertThat(cart).apply { items.forEach(::contains) }
            assertThat(cart).run { items.forEach(if (paid)::contains else check) }
            assertThat(cart).run { carts.forEach(Cart::pay) }
            assertThat(cart).run { mapper.readValue(json, Array<Cart>::class.java) }
            assertThat(cart).let block@{ it.isEqualTo(other) }
            assertThat(cart).also label@{ println(it) }.isEqualTo(other)
            assertThat(cart).let({ it.isEqualTo(other) })
            assertThat(cart).let<CartAssert, Unit> check@{ it.isEqualTo(other) }
            assertThat(cart).let(fun(a) { a.isEqualTo(other) })
            assertThat(cart).let(verifier { a -> a.isEqualTo(other) })
            """.trimIndent()

        assertThat(lines(AssertjAssertionWithoutCheck(), text)).containsExactly(1)
    }

    @Test
    fun `leaves out an assertion that the test passes on, also with a qualifier or a declared type`() {
        val text =
            """
            softly.assertThat(cart)
            val unused = softly.assertThat(cart)
            var ignored = assertThat(cart)
            verify(softly.assertThat(cart))
            return Assertions.assertThat(cart)
            var qualified = Assertions.assertThat(cart); qualified.isEqualTo(other)
            val typed: ObjectAssert<Cart> = assertThat(cart)
            stored = assertThat(cart)
            stored += assertThat(cart)
            return@check assertThat(cart)
            verify<Cart>(assertThat(cart))
            fun a() { val unread = assertThat(cart) }
            fun b() { val printed = assertThat(cart); println(printed) }
            if (cart.free) return@forEach
            assertThat(cart.price)
            if (cart.free) return
            assertThat(cart.price)
            """.trimIndent()

        assertThat(lines(AssertjAssertionWithoutCheck(), text)).containsExactly(1, 2, 3, 12, 13, 15, 17)
    }

    @Test
    fun `finds a constant in a chain, but not one that a lambda or another check compares`() {
        val text =
            """
            assertThat(1 + 1).also { println(it) }.isEqualTo(2)
            assertThat(300).also { it.isEqualTo(cart.total()) }
            assertThat(300).isPositive().also { it.isEqualTo(cart.total()) }
            assertThat(300).isPositive().isEqualTo(cart.total())
            assertThat(300).isEqualTo(cart.total()).isPositive()
            assertThat(300).satisfies { a -> cart.verify(a) }
            assertThat(300).describedAs("total")
            """.trimIndent()

        assertThat(lines(AssertjTrivialAssertion(), text)).containsExactly(1)
    }

    @Test
    fun `finds a broad exception next to a scope function, whose lambda can hold another check`() {
        val text =
            """
            assertThatThrownBy { pay() }.isInstanceOf(Exception::class.java).also { println(it) }
            assertThat(catchThrowable { pay() }).isNotNull().also { it.hasMessage("negative") }
            assertThat(catchThrowable { pay() }).isNotNull().also { println(it) }
            """.trimIndent()

        assertThat(lines(AssertjBroadException(), text)).containsExactly(1, 3)
    }

    @Test
    fun `finds isNotNull after any receiver, and isNotEmpty only in the chain of an assertion`() {
        val text =
            """
            assertThat(cart.items).isNotEmpty()
            assertThat(cart).also { it.isNotNull() }
            assertCart(cart).isNotNull()
            with(assertThat(cart)) { this.isNotNull() }
            (asserted(cart) as CartAssert).isNotNull()
            assertThat(body as Map<String, Any>).isNotEmpty()
            then(cart.items).isNotEmpty()
            then(body as Map<String, Any>).isNotEmpty()
            then(cart.items, ItemAssert::class.java).isNotEmpty()
            assertThatList(cart.items).isNotEmpty()
            softly.assertThat(cart.items).isNotEmpty()
            org.assertj.core.api.BDDAssertions.then(cart.items).isNotEmpty()
            assertThat(carts.filter { it.items.isNotEmpty() }).containsExactly(cart)
            assertThat(Row(1, cart.items.isNotEmpty())).isEqualTo(row)
            if (carts.isNotEmpty()) pay()
            verify(shop).order(isNotNull())
            assertThat(cart).isNotNull(reason)
            fun CartAssert.isNotNull() = isNotEqualTo(null)
            fun CartAssert.isNotNull(): CartAssert = isNotEqualTo(null)
            fun CartAssert.isNotNull() { isNotEqualTo(null) }
            assertThat(cart.paid).isTrue()
            if (response.then().extract().path<List<Int>>("ids").isNotEmpty()) pay()
            if (store.save(cart).then(store.findAll()).block()!!.isNotEmpty()) pay()
            if (then.isNotEmpty()) pay()
            response.run { check(then().extract().path<List<Int>>("ids").isNotEmpty()) }
            if (response.then().assertThat().extract().path<List<Int>>("ids").isNotEmpty()) pay()
            if (valid.assertThat().extract().path<List<Int>>("ids").isNotEmpty()) pay()
            """.trimIndent()

        assertThat(lines(AssertjWeakAssertion(), text)).isEqualTo((1..12).toList())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "assertThat(cart).also { println(it)",
            "assertThat(cart).let<A, B> { println(it)",
            "assertThat(cart).also { a# -> println(a#)",
            "val a# = assertThat(cart).also { println(it)"
        ]
    )
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads nested scope functions in time linear in their depth`(level: String) {
        val levels = (1..DEPTH).joinToString("") { level.replace("#", "$it") + "\n" }

        val (found, work) = withCpuTime { lines(AssertjAssertionWithoutCheck(), levels + "}".repeat(DEPTH)) }

        assertThat(found).isEqualTo((1..DEPTH).toList())
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val LINEAR_SECONDS = 5L
        const val DEPTH = 80_000
    }
}
