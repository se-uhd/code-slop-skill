package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration

/** The forms of a defect that the Kotlin detectors find, each next to a form that passes. */
class KotlinFormsTest {
    @TempDir
    lateinit var root: Path

    private val path = "src/test/kotlin/CartTest.kt"

    private fun lines(
        detector: Detector,
        text: String,
        production: Map<String, String> = emptyMap()
    ) = Detection(root).lines(detector, path, text, production)

    @Test
    fun `finds a private test, a test of an inner class without Nested, and a test in an annotation group`() {
        val text =
            """
            @Test
            private fun hidden() {
            }
            inner class Plain {
                @Test
                fun neverRuns() {
                }
            }
            @Nested
            inner class Grouped {
                @Test
                fun runs() {
                }
            }
            inner class Helper {
                fun help() {}
            }
            @[Test Tag("fast")] fun grouped() = 1
            @Test
            internal fun visible() {
            }
            """.trimIndent()

        assertThat(lines(Junit5RejectedTest(), text)).containsExactly(2, 4, 18)
    }

    @Test
    fun `finds an assumption that always skips and an abort without a reason`() {
        val text =
            """
            assumeTrue(false)
            assumeTrue(false, "Waits for issue 42 of the price service")
            assumeFalse(true)
            assumeFalse(false)
            assumeTrue(ready())
            Assumptions.abort<Unit>()
            Assumptions.abort<Unit>("Waits for issue 42")
            throw TestAbortedException()
            throw TestAbortedException("")
            throw TestAbortedException("Waits for issue 42")
            val e = TestAbortedException()
            other.assumeTrue(false)
            """.trimIndent()
        val imports =
            "import org.junit.jupiter.api.Assumptions.assumeTrue\n" +
                "import org.junit.jupiter.api.Assumptions.assumeFalse\n"

        assertThat(lines(Junit5DisabledWithoutReason(), imports + text).map { it - 2 }).containsExactly(1, 3, 6, 8, 9)
    }

    @Test
    fun `finds a catch of AssertionFailedError and an unread runCatching of an assertion, also in a first function`() {
        val catches = "try { check() } catch (e: AssertionFailedError) { }\ntry { check() } catch (e: IOException) { }"
        val text =
            """
            fun discarded() {
                runCatching { assertThat(total).isEqualTo(3) }
                runCatching { save() }
                val kept = runCatching { assertThat(total).isEqualTo(3) }
                runCatching { assertEquals(3, total) }.getOrThrow()
                runCatching { verify(store).save(any()) }
                save()
            }
            fun last() {
                runCatching { assertThat(total).isEqualTo(3) }
            }
            val lambda = { runCatching { assertThat(total).isEqualTo(3) } }
            """.trimIndent()

        assertThat(lines(Junit5CatchesAssertionError(), catches)).containsExactly(1)
        assertThat(lines(JvmRunCatchingAssertion(), text)).containsExactly(2, 6, 10)
        assertThat(lines(JvmRunCatchingAssertion(), "fun last() {\n$LAST_CHECK\n}\n")).containsExactly(2)
    }

    @Test
    fun `finds an unread runCatching of an assertion at the end of an extension with a nullable receiver`() {
        val generic = "fun <T> List<T>?.last() {\n$LAST_CHECK\n}\n"

        assertThat(lines(JvmRunCatchingAssertion(), "fun Cart?.last() {\n$LAST_CHECK\n}\n")).containsExactly(2)
        assertThat(lines(JvmRunCatchingAssertion(), generic)).containsExactly(2)
    }

    @Test
    fun `a runCatching after a word on the line above is a statement, and after an operator it is a value`() {
        val text =
            """
            fun discarded() {
                val total = count
                runCatching { assertThat(total).isEqualTo(3) }
                val kept =
                    runCatching { assertThat(total).isEqualTo(3) }
                save()
            }
            """.trimIndent()

        assertThat(lines(JvmRunCatchingAssertion(), text)).containsExactly(3)
    }

    @Test
    fun `a runCatching that ends a block other than a function body, or the text, does not give a finding`() {
        val block =
            """
            fun check(ok: Boolean) {
                if (ok) {
                    runCatching { assertThat(total).isEqualTo(3) }
                }
            }
            """.trimIndent()

        assertThat(lines(JvmRunCatchingAssertion(), block)).isEmpty()
        assertThat(lines(JvmRunCatchingAssertion(), "runCatching { assertThat(total).isEqualTo(3) }")).isEmpty()
        assertThat(
            lines(JvmRunCatching(), "runCatching { save() }\nrunCatching größe@{ save() }")
        ).containsExactly(1, 2)
        assertThat(lines(JvmRunCatchingAssertion(), "check(total) {\n$LAST_CHECK\n}\n")).isEmpty()
        assertThat(lines(JvmRunCatchingAssertion(), "fun check(ok: Boolean) { if (ok) {$LAST_CHECK } }\n")).isEmpty()
    }

    @Test
    fun `finds an expected failure of any exception in AssertJ and in runCatching`() {
        val text =
            """
            assertThatException().isThrownBy { order(-1) }
            assertThatIllegalArgumentException().isThrownBy { order(-1) }
            assertThatThrownBy { order(-1) }.isInstanceOfAny(IllegalStateException::class.java, Exception::class.java)
            assertThatThrownBy { order(-1) }.isInstanceOfAny(IllegalStateException::class.java)
            assertThat(catchThrowable { order(-1) }).isNotNull()
            assertThat(catchThrowable { order(-1) }).hasMessage("negative")
            assertThat(catchThrowable { order(-1) }).isNotNull().hasMessage("negative")
            """.trimIndent()
        val junit =
            """
            assertTrue(runCatching { order(-1) }.isFailure)
            assertFalse(runCatching { order(-1) }.isSuccess)
            assertTrue(runCatching { order(1) }.isSuccess)
            assertTrue(runCatching { order(-1) }.getOrNull() == null)
            assertTrue(result.isFailure)
            assertTrue(runCatching order@{ order(-1) }.isFailure)
            assertTrue(runCatching(::order).isFailure)
            assertTrue(runCatching<Order> { order(-1) }.isFailure)
            assertTrue(runCatching { order(-1) }.isFailure == expected)
            assertTrue(runCatching.isFailure)
            """.trimIndent()

        assertThat(lines(AssertjBroadException(), STAR + text).map { it - 1 }).containsExactly(1, 3, 5)
        assertThat(lines(Junit5BroadException(), junit)).containsExactly(1, 2, 6, 7, 8)
    }

    @Test
    fun `finds a check for a value at the end of a chain, and none before another link`() {
        val text =
            """
            assertThat(cart.id).isNotNull()
            assertThat(cart.items).isNotNull().isNotEmpty()
            assertThat(cart).also { it.isNotNull() }
            assertThat(cart.items).isNotEmpty().allSatisfy { assertThat(it.id).isEqualTo(cart.id) }
            assertThat(cart.items)
                .isNotEmpty()
                .first()
                .isNotNull()
            assertThat(cart.items).isNotEmpty()?.hasSize(1)
            assertThat(cart.items).isNotEmpty()!!.hasSize(1)
            assertThat(cart.items).isNotEmpty()!!
            assertThat(cart.items).isNotEmpty() ?: error("empty")
            assertThat(cart.items)
                .isNotEmpty()
                ?.hasSize(1)
            assertThat(cart.items)
                .isNotEmpty()!!
                .hasSize(1)
            """.trimIndent()

        assertThat(lines(AssertjWeakAssertion(), STAR + text).map { it - 1 }).containsExactly(1, 2, 3, 8, 11, 12)
    }

    @Test
    fun `finds a self-comparison after another check, a constant, and a BDD assertion of AssertJ`() {
        val text =
            """
            assertThat(total).isNotNull().isEqualTo(total)
            assertThat(1 + 1).isEqualTo(2)
            then(total).isEqualTo(total)
            assertThat(items).first().isEqualTo(items)
            assertThat(total).isNotNull().isEqualTo(other)
            assertThat(total + 1).isEqualTo(4)
            assertThat(total).usingRecursiveComparison().isEqualTo(total)
            """.trimIndent()
        val imports = STAR + "import org.assertj.core.api.BDDAssertions.then\n"

        assertThat(lines(AssertjTrivialAssertion(), imports + text).map { it - 2 }).containsExactly(1, 2, 3, 7)
    }

    @Test
    fun `finds an assertion of JUnit with named arguments and a literal that cannot be null`() {
        val text =
            """
            assertEquals(expected = total, actual = total)
            assertTrue(actual = true)
            assertNotNull(1)
            assertNotNull("text")
            assertNotNull(null)
            assertNull(null)
            assertNull(total)
            assertNotNull(total)
            assertEquals(expected = 3, actual = total)
            assertEquals(-1, -1)
            """.trimIndent()

        assertThat(lines(Junit5TrivialAssertion(), text)).containsExactly(1, 2, 3, 4, 6, 10)
    }

    @Test
    fun `finds an assertion that a function of Kotlin passes on without a check`() {
        val text =
            """
            assertThat(cart).also { println(it) }
            then(cart)
            assertThat(cart).also { it.isNotNull() }
            assertThat(cart).run { isEqualTo(other) }
            assertThat(cart).let { it.hasSize(1) }
            with(assertThat(cart)) { isEqualTo(other) }
            val assertion = assertThat(cart)
            assertion.isEqualTo(other)
            val unused = assertThat(cart)
            assertThat(cart).toString()
            assertThat(cart).apply { logger.info("checked") }
            assertThat(cart).also { logger.info("checked") }
            assertThat(cart).also { it.also { println("x") } }
            assertThat(cart).also { cart.items.let { items -> it.isEqualTo(items) } }
            assertThat(cart).also { if (paid) { it.isEqualTo(other) } }
            assertThat(cart).also({ it.isEqualTo(other) })
            assertThat(cart).apply { isEqualTo(other) }
            (assertThat(cart))
            val cart = assertThat(cart)
            """.trimIndent()
        val imports = STAR + "import org.assertj.core.api.BDDAssertions.then\n"

        assertThat(lines(AssertjAssertionWithoutCheck(), imports + text).map { it - 2 })
            .containsExactly(1, 2, 9, 10, 11, 12, 18, 19)
    }

    @Test
    fun `finds a qualified verify of Mockito without its call`() {
        val text =
            """
            Mockito.verify(store)
            Mockito.verify(store).save(order)
            org.mockito.Mockito.verify(store)
            audit.verify(store)
            verify(totp, never()).verify(any(), any())
            """.trimIndent()
        val imports = "import org.mockito.kotlin.verify\n"

        assertThat(lines(MockitoVerifyWithoutCall(), imports + text).map { it - 1 }).containsExactly(1, 3)
    }

    @Test
    fun `finds a park, a latch that nobody counts down, a reference to sleep, and a poll delay`() {
        val text =
            """
            LockSupport.parkNanos(1_000_000)
            CountDownLatch(1).await(1, TimeUnit.SECONDS)
            latch.await(1, TimeUnit.SECONDS)
            CountDownLatch(1).await()
            listOf(100L).forEach(Thread::sleep)
            await().pollDelay(2, TimeUnit.SECONDS).until { ready() }
            await().pollDelay(Duration.ZERO).until { ready() }
            await().pollDelay(0, TimeUnit.SECONDS).until { ready() }
            other.pollDelay(2, TimeUnit.SECONDS)
            await().atMost(2, TimeUnit.SECONDS).until { ready() }
            """.trimIndent()
        val imports = "import org.awaitility.Awaitility.await\n"

        assertThat(lines(JvmSleep(), imports + text).map { it - 1 }).containsExactly(1, 2, 5, 6)
    }

    @Test
    fun `finds a delay on a dispatcher of threads and in a named block of runBlocking`() {
        val text =
            """
            fun virtual() = runTest {
                withContext(Dispatchers.Default) { delay(1000) }
                withContext(Dispatchers.IO) { delay(1000) }
                launch(Dispatchers.Default) { delay(1000) }
                withContext(coroutineContext) { delay(1000) }
                delay(1000)
            }
            fun blocking() {
                runBlocking(block = { delay(1000) })
            }
            """.trimIndent()

        assertThat(lines(JvmSleep(), text)).containsExactly(2, 3, 4, 9)
    }

    @Test
    fun `finds a suppression of invisible members and the field utilities of Commons Lang`() {
        val text =
            """
            @Suppress("INVISIBLE_MEMBER")
            @Suppress("UNUSED_VARIABLE")
            fun reads() = FieldUtils.readField(cart, "items", true)
            @SuppressWarnings("INVISIBLE_REFERENCE")
            """.trimIndent()

        assertThat(lines(JvmReflection(), text)).containsExactly(1, 3)
    }

    @Test
    fun `finds a source path below the working directory, its parent, or a variable that holds it`() {
        val text =
            $$"""
            val projectDir = File(".")
            val rootDir = Path.of("")
            val tempDir = createTempDir()
            fun reads() {
                File("$projectDir/src/main/kotlin/Cart.kt").readText()
                File("${rootDir}/src/main/kotlin/Cart.kt").readText()
                File("$tempDir/src/main/kotlin/Cart.kt").readText()
                File("../shop/src/main/kotlin/Cart.kt").readText()
                File(System.getProperty("user.dir"), "src/main/kotlin/Cart.kt").readText()
                File(tempDir, "src/main/kotlin/Cart.kt").readText()
            }
            """.trimIndent()

        assertThat(lines(JvmSourceText(), text)).containsExactly(5, 6, 8, 9)
    }

    @Test
    fun `finds a limit through a property reference, a scope function, an extension, and a context`() {
        val production =
            mapOf("src/main/kotlin/Limits.kt" to "package shop\n\nobject Limits {\n    const val MAX_CUPS = 3\n}\n")
        val text =
            """
            package shop

            val a = Limits::MAX_CUPS.get()
            val b = Limits.let { it.MAX_CUPS }
            val c = Limits.also { println(it.MAX_CUPS) }
            val d = with(shop.Limits) { MAX_CUPS }
            val e = Other.let { it.MAX_CUPS }
            fun Limits.over() = MAX_CUPS + 1
            fun Other.over() = MAX_CUPS + 1
            context(Limits)
            fun above(): Int {
                return MAX_CUPS + 1
            }
            fun plain() = 4
            """.trimIndent()

        assertThat(lines(JvmBoundaryConstant(), text, production)).containsExactly(3, 4, 5, 6, 8, 12)
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads nested arguments and nested variables in time linear in their depth`() {
        val variables = "val a = run {\n".repeat(DEPTH) + "File(\"src/main/App.kt\")" + "}".repeat(DEPTH)
        val runs =
            listOf(
                JvmSleep() to nested("check(\n", "Thread.sleep(1)"),
                JvmSleep() to nested("launch(\n", "Thread.sleep(1)"),
                JvmSourceText() to nested("File(\n", "File(\"src/main/App.kt\")"),
                JvmSourceText() to variables,
                Junit5BroadException() to JUNIT + nested("check(\n", "assertFails { }"),
                Junit5DisabledWithoutReason() to JUNIT + nested("check(\n", "Assumptions.assumeTrue(false)"),
                Junit5DisabledWithoutReason() to JUNIT + nested("check(1,\n", "Assumptions.assumeTrue(false)")
            ).map { [detector, text] -> withCpuTime { lines(detector, text) } }

        assertThat(runs).allSatisfy { [found, work] ->
            assertThat(found).containsExactly(DEPTH + 1)
            assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
        }
    }

    private fun nested(
        call: String,
        innermost: String
    ) = call.repeat(DEPTH) + innermost + ")".repeat(DEPTH)

    private companion object {
        const val LINEAR_SECONDS = 5L
        const val DEPTH = 160_000
        const val JUNIT = "import org.junit.jupiter.api.*; "
        const val STAR = "import org.assertj.core.api.Assertions.*\n"
        const val LAST_CHECK = "    runCatching { assertThat(total).isEqualTo(3) }"
    }
}
