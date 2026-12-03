package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class KotlinDetectorsTest {
    @TempDir
    lateinit var root: Path

    private val path = "src/test/kotlin/CartTest.kt"

    private fun lines(
        detector: Detector,
        text: String,
        production: Map<String, String> = emptyMap(),
        config: Config = Config.EMPTY
    ) = Detection(root, config).lines(detector, path, text, production)

    private val assertj =
        "import org.assertj.core.api.Assertions.assertThat\n" +
            "import org.assertj.core.api.Assertions.assertThatCode\n" +
            "import org.assertj.core.api.Assertions.assertThatExceptionOfType\n" +
            "import org.assertj.core.api.Assertions.assertThatThrownBy\n"

    private fun prefixes(vararg prefixes: String) =
        Config(
            mapOf(
                "tests" to
                    mapOf(
                        "rules" to mapOf("boundary-from-production-constant" to mapOf("prefixes" to prefixes.toList()))
                    )
            )
        )

    @Test
    fun `finds an assertion builder without a check`() {
        val text =
            """
            assertThat(total)
            assertThat(total).isEqualTo(300)
            assertThat(total)
                .isEqualTo(300)
            assertThat(order)?.isEqualTo(order)
            assertThatThrownBy { order(-1) }
            assertThatCode { order(1) }.doesNotThrowAnyException()
            assertThat(total
            """.trimIndent()

        assertThat(lines(AssertjAssertionWithoutCheck(), assertj + text).map { it - 4 }).containsExactly(1, 6)
    }

    @Test
    fun `skips an assertion builder that a helper returns`() {
        val text =
            """
            private fun assertThatTotal(cart: Cart): AbstractIntegerAssert<*> =
                assertThat(cart.total())

            private fun assertThatCount(cart: Cart): AbstractIntegerAssert<*> {
                return assertThat(cart.count())
            }

            @Test
            fun `adds the price`() {
                val assertion = assertThat(cart.total())
            }
            """.trimIndent()

        assertThat(lines(AssertjAssertionWithoutCheck(), assertj + text).map { it - 4 }).containsExactly(10)
    }

    @Test
    fun `finds an assertion of a literal or of a value with itself`() {
        val text =
            """
            assertThat(true).isTrue()
            assertThat(total).isEqualTo(total)
            assertThat(1).isEqualTo(1)
            assertThat("a").isNotEqualTo("b")
            assertThat(300).isEqualTo(cart.total())
            assertThat(cart.total()).isEqualTo(300)
            assertThat(cart).isSameAs(cart)
            assertThat(cart).isSameAs(store.cart())
            """.trimIndent()

        assertThat(lines(AssertjTrivialAssertion(), assertj + text).map { it - 4 }).containsExactly(1, 2, 3, 4, 7)
    }

    @Test
    fun `finds a broad expected exception of AssertJ`() {
        val text =
            """
            assertThatThrownBy { service.order(-1) }.isExactlyInstanceOf(Exception::class.java)
            assertThatThrownBy { service.order(-1) }.isNotInstanceOf(RuntimeException::class.java)
            assertThatExceptionOfType(RuntimeException::class.java).isThrownBy { service.order(-1) }
            assertThatExceptionOfType(InvalidQuantityException::class.java).isThrownBy { service.order(-1) }
            assertThatThrownBy { service.order(-1) }.hasMessage("x").isInstanceOf(InvalidQuantityException::class.java)
            """.trimIndent()

        assertThat(lines(AssertjBroadException(), assertj + text).map { it - 4 }).containsExactly(1, 3)
    }

    @Test
    fun `finds an assertion of JUnit that cannot fail`() {
        val text =
            """
            assertTrue(true)
            assertFalse(false)
            assertTrue { total == total }
            assertFalse(cart.isEmpty())
            assertSame(cart, cart)
            assertSame(cart, store.cart())
            assertEquals(300, cart.total())
            assertNotNull(cart)
            """.trimIndent()

        assertThat(lines(Junit5TrivialAssertion(), text)).containsExactly(1, 2, 3, 5)
    }

    @Test
    fun `finds a disabled test whose reason has fewer than two words`() {
        val text =
            """
            @Disabled("Fails upstream")
            @Test
            fun `rejects a negative price`() {
            }
            @Disabled(value = "x")
            @Test
            fun `rejects a missing price`() {
            }
            @Ignore
            @Test
            fun `rejects a zero price`() {
            }
            """.trimIndent()

        assertThat(lines(Junit5DisabledWithoutReason(), text)).containsExactly(5, 9)
    }

    @Test
    fun `finds call counts and call order of Mockito and MockK`() {
        val mockito =
            """
            val order = inOrder(store, mailer)
            verify(store, times(2)).save(item)
            verify(store, times(1)).save(item)
            verify(store, never()).delete(item)
            assertThat(mockingDetails(store).invocations).hasSize(2)
            """.trimIndent()
        val mockk =
            """
            verifyOrder { store.save(item) }
            verifySequence { store.save(item) }
            verify(exactly = 2) { store.save(item) }
            verify(exactly = 1) { store.save(item) }
            verify { store.save(item) }
            confirmVerified(store)
            """.trimIndent()

        assertThat(lines(MockitoInteractions(), mockito)).containsExactly(1, 2, 5)
        assertThat(lines(MockkInteractions(), mockk)).containsExactly(1, 2, 3)
    }

    @Test
    fun `finds a test function that returns a value`() {
        val text =
            """
            @Test
            fun `adds the price`() = assertThat(cart.total()).isEqualTo(300)
            @Test
            fun `keeps a block body`() {
            }
            @ParameterizedTest
            fun counts(): Int {
                return 1
            }
            @RepeatedTest(2)
            fun `declares Unit`(): Unit {
            }
            @Test
            fun `runs a coroutine`() = runTest {
            }
            @Test
            fun blocks() = runBlocking<Unit> {
            }
            @Test
            fun ends() = Unit
            @Test
            fun `returns a list`(): List<String> {
                return emptyList()
            }
            @Test
            fun broken(
            """.trimIndent()

        assertThat(lines(Junit5RejectedTest(), assertj + text).map { it - 4 }).containsExactly(2, 7, 22)
    }

    @Test
    fun `ignores a test annotation that no function follows`() {
        assertThat(lines(Junit5RejectedTest(), "class A {\n    @Test\n}\n")).isEmpty()
    }

    @Test
    fun `reads a return type at the end of the file`() {
        assertThat(lines(Junit5RejectedTest(), "@Test\nfun pending(): Int")).containsExactly(2)
        assertThat(lines(Junit5RejectedTest(), "@Test\nfun pending(): Unit")).isEmpty()
    }

    @Test
    fun `finds a test function that returns a value after other annotations and modifiers`() {
        val text =
            """
            @Test
            @DisplayName("adds the price")
            internal fun adds() = assertThat(cart.total()).isEqualTo(300)
            @Test @Tag("slow") fun waits() = assertThat(cart.await()).isTrue()
            """.trimIndent()

        assertThat(lines(Junit5RejectedTest(), assertj + text).map { it - 4 }).containsExactly(3, 4)
    }

    @Test
    fun `finds a test that reads the production source text`() {
        val text =
            """
            val source = Path.of("src/main/kotlin/Cart.kt").readText()
            val resource = File("cli/src/main/resources/prices.txt")
            val name = "src/main/kotlin/Cart.kt"
            val test = Path.of("src/test/kotlin/CartTest.kt")
            """.trimIndent()

        assertThat(lines(JvmSourceText(), text)).containsExactly(1, 2)
    }

    @Test
    fun `joins the path from strings, and skips a path under another directory`() {
        val text =
            """
            File(tempDir, "src/main/kotlin/Cart.kt").writeText("class Cart")
            val source = Path.of("src", "main", "kotlin", "Cart.kt")
            """.trimIndent()

        assertThat(lines(JvmSourceText(), text)).containsExactly(2)
    }

    @Test
    fun `finds a limit that the test takes from a production constant`() {
        val production =
            mapOf(
                "src/main/kotlin/Limits.kt" to
                    "package shop\n\nobject Bounds {\n    const val MAX_ITEMS = 5\n    const val CAP = 9\n}\n"
            )
        val text =
            """
            import shop.Bounds.MAX_ITEMS
            import shop.Bounds

            val many = Bounds.MAX_ITEMS + 1
            val other = Bounds.CAP
            val bare = MAX_ITEMS - 1
            val foreign = Other.MAX_ITEMS
            val unknown = MIN_PRICE
            """.trimIndent()

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(4, 6)
        assertThat(lines(JvmConstraintConstant(), text, production, prefixes("CAP"))).containsExactly(4, 5, 6)
    }

    @Test
    fun `reports each limit of a line and names it`() {
        val production =
            mapOf(
                "src/main/kotlin/Limits.kt" to
                    "object Bounds {\n    const val MAX_ITEMS = 5\n    const val MIN_ITEMS = 1\n}\n"
            )
        val text = "val range = Bounds.MIN_ITEMS..Bounds.MAX_ITEMS\n"

        val findings = Detection(root).findings(JvmConstraintConstant(), path, text, production)

        assertThat(findings.map { it.line }).containsExactly(1, 1)
        assertThat(findings[0].message).contains("MIN_ITEMS")
        assertThat(findings[1].message).contains("MAX_ITEMS")
    }

    @Test
    fun `finds a top-level constant through its import, not through the name of its file`() {
        val production = mapOf("src/main/kotlin/Prices.kt" to "package shop\n\nconst val MIN_PRICE = 1\n")
        val text = "import shop.MIN_PRICE\n\nval cheap = MIN_PRICE - 1\nval named = Prices.MIN_PRICE\n"

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(3)
    }

    @Test
    fun `finds a top-level constant of a package with several segments`() {
        val production = mapOf("src/main/kotlin/Limits.kt" to "package shop.cart\n\nconst val MAX_ITEMS = 5\n")
        val text = "import shop.cart.MAX_ITEMS\n\nval many = MAX_ITEMS + 1\n"

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(3)
    }

    @Test
    fun `skips a constant that the test declares under the name of a production constant`() {
        val production = mapOf("src/main/kotlin/Limits.kt" to "package shop\n\nconst val MAX_ITEMS = 5\n")
        val text = "package shop\n\nprivate const val MAX_ITEMS = 3\n\nval many = MAX_ITEMS + 1\n"

        assertThat(lines(JvmConstraintConstant(), text, production)).isEmpty()
    }

    @Test
    fun `finds a limit in the scope of with and run, and after another argument`() {
        val production =
            mapOf(
                "src/main/kotlin/Limits.kt" to
                    "object Bounds {\n    const val MAX_ITEMS = 5\n    const val MIN_ITEMS = 1\n}\n"
            )
        val text =
            """
            val many = with(Bounds) { MAX_ITEMS + 1 }
            val few = Bounds.run { MIN_ITEMS }
            val sizes = listOf(0, Bounds.MAX_ITEMS + 1)
            val other = cart.run { MAX_ITEMS }
            """.trimIndent()

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(1, 2, 3)
    }

    @Test
    fun `finds a top-level limit in the scope of run, apply, let, and also on this, which keep the scope`() {
        val production = mapOf("src/main/kotlin/Limits.kt" to "package shop\n\nconst val MAX_ITEMS = 5\n")
        val text =
            """
            package shop

            class CartTest {
                fun limits() {
                    val run = this.run { MAX_ITEMS + 1 }
                    val apply = this.apply { MAX_ITEMS }
                    val let = this.let { MAX_ITEMS }
                    val also = this.also { MAX_ITEMS }
                }
            }
            """.trimIndent()

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(5, 6, 7, 8)
    }

    @Test
    fun `finds the class of a constant in a companion object with a name`() {
        val production =
            mapOf(
                "src/main/kotlin/Order.kt" to
                    """
                    package shop

                    class Order(val items: List<String>) {
                        companion object Limits {
                            const val MAX_ITEMS = 50
                        }
                    }
                    """.trimIndent()
            )
        val text = "val many = List(Order.MAX_ITEMS + 1) { \"item\" }\n"

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(1)
    }

    @Test
    fun `finds the class of a constant after a lambda parameter and a nested class without a body`() {
        val production =
            mapOf(
                "src/main/kotlin/Handler.kt" to
                    """
                    package shop

                    class Handler(val onDone: () -> Unit = {}) {
                        companion object {
                            const val MAX_RETRIES = 3
                        }
                    }
                    """.trimIndent(),
                "src/main/kotlin/Cart.kt" to
                    """
                    package shop

                    class Cart(val items: List<String>) {
                        data class Item(val id: Int)
                        internal companion object {
                            const val MIN_ITEMS = 1
                        }
                    }
                    """.trimIndent()
            )
        val text = "val retries = Handler.MAX_RETRIES + 1\nval empty = Cart.MIN_ITEMS - 1\n"

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(1, 2)
    }

    @Test
    fun `finds no limit without production constants`() {
        assertThat(lines(JvmConstraintConstant(), "val many = Bounds.MAX_ITEMS + 1\n")).isEmpty()
    }

    @Test
    fun `reports reflection in an import, and a sleep only outside a loop`() {
        val text =
            """
            import kotlin.reflect.full.memberProperties

            fun waits() {
                Thread.sleep(10); TimeUnit.SECONDS.sleep(1)
                while (!ready()) {
                    Thread.sleep(10)
                }
            }
            """.trimIndent()

        assertThat(lines(JvmReflection(), text)).containsExactly(1)
        assertThat(lines(JvmSleep(), text)).containsExactly(4)
    }

    @Test
    fun `reports a star import of kotlin reflect full, and access that a test opens`() {
        val text =
            """
            import kotlin.reflect.full.*

            val method = Cart::class.java.getMethod("total")
            method.setAccessible(true)
            method.setAccessible(false)
            """.trimIndent()

        assertThat(lines(JvmReflection(), text)).containsExactly(1, 4)
    }

    @Test
    fun `finds a delay in runBlocking, and no delay in runTest`() {
        val text =
            """
            @Test
            fun blocks() = runBlocking {
                delay(100)
            }
            @Test
            fun `runs on virtual time`() = runTest {
                delay(100)
            }
            """.trimIndent()

        assertThat(lines(JvmSleep(), text)).containsExactly(3)
    }

    @Test
    fun `skips a call count in a loop, which counts the calls of one item`() {
        val text = "fun checks() {\n    for (item in items) {\n        verify(store, times(1)).save(item)\n    }\n}\n"

        assertThat(lines(MockitoInteractions(), text)).isEmpty()
    }

    @Test
    fun `skips a match in an import`() {
        val text =
            """
            import org.springframework.boot.test.system.CapturedOutput

            fun prints(output: CapturedOutput) {
            }
            """.trimIndent()

        assertThat(lines(SpringOutputCapture(), text)).containsExactly(3)
    }

    @Test
    fun `finds a test that redirects the console of System`() {
        val text =
            """
            val buffer = ByteArrayOutputStream()
            System.setOut(PrintStream(buffer))
            System.setErr(PrintStream(buffer))
            printer.setOut(PrintStream(buffer))
            setOut(PrintStream(buffer))
            """.trimIndent()

        assertThat(lines(SpringOutputCapture(), text)).containsExactly(2, 3)
    }
}
