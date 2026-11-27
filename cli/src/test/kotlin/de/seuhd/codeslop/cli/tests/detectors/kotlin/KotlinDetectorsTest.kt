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

    private fun prefixes(vararg prefixes: String) =
        Config(mapOf("tests" to mapOf("rules" to mapOf("T2b" to mapOf("prefixes" to prefixes.toList())))))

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

        assertThat(lines(AssertjAssertionWithoutCheck(), text)).containsExactly(1, 6)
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

        assertThat(lines(Junit5TestReturnsValue(), text)).containsExactly(2, 7, 22)
    }

    @Test
    fun `ignores a test annotation that no function follows`() {
        assertThat(lines(Junit5TestReturnsValue(), "class A {\n    @Test\n}\n")).isEmpty()
    }

    @Test
    fun `reads a return type at the end of the file`() {
        assertThat(lines(Junit5TestReturnsValue(), "@Test\nfun pending(): Int")).containsExactly(2)
        assertThat(lines(Junit5TestReturnsValue(), "@Test\nfun pending(): Unit")).isEmpty()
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
    fun `finds a limit that the test takes from a production constant`() {
        val production =
            mapOf(
                "src/main/kotlin/Limits.kt" to
                    "package shop\n\nobject Bounds {\n    const val MAX_ITEMS = 5\n    const val LIMIT = 9\n}\n"
            )
        val text =
            """
            import shop.Bounds.MAX_ITEMS
            import shop.Bounds

            val many = Bounds.MAX_ITEMS + 1
            val other = Bounds.LIMIT
            val bare = MAX_ITEMS - 1
            val foreign = Other.MAX_ITEMS
            val unknown = MIN_PRICE
            """.trimIndent()

        assertThat(lines(JvmConstraintConstant(), text, production)).containsExactly(4, 6)
        assertThat(lines(JvmConstraintConstant(), text, production, prefixes("LIMIT"))).containsExactly(5)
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
}
