package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration

/**
 * Edge cases of the test level rules. A level comes from a name, a tag, a folder, or the KDoc, and a value comes from a
 * response, a client of the production code, a store, a port, or a property. A wait and a setup precondition check
 * nothing.
 */
class LevelEdgesTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        files: Map<String, String>,
        path: String
    ): List<Int> =
        RepositoryScan(root, detectors = listOf(detector))
            .scan(PRODUCTION + files, listOf(path))
            .errors
            .filter { it.rule == detector.rule }
            .map { it.line }

    private fun checks(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> = lines(CHECKS, others + (path to text), path)

    private fun system(
        members: String,
        body: String,
        head: String = ""
    ): String =
        """
        |${head}class OrderSystemTest {
        |    @Autowired
        |    lateinit var orders: OrderService
        |
        |    @Autowired
        |    lateinit var client: TestRestTemplate
        |${members.prependIndent("    ")}
        |
        |    @Test
        |    fun `an order adds a line`() {
        |${body.prependIndent("        ")}
        |    }
        |}
        """.trimMargin()

    private fun line(
        text: String,
        part: String
    ): Int = text.lines().indexOfFirst { part in it } + 1

    @Test
    fun `passes a value of a response that a mapper or a client of the production code gives`() {
        val text =
            system(
                "@Autowired\nlateinit var mapper: OrderMapper\n\n@Autowired\nlateinit var api: ApiClient",
                """
                val dto = client.getForObject("/orders/1", String::class.java)!!
                assertThat(mapper.toOrder(dto)).isEqualTo("tea")
                assertThat(api.orders()).containsExactly("tea")
                kotlin.test.assertEquals(actual = dto.length, expected = orders.all().size)
                kotlin.test.assertEquals(expected = 3, actual = orders.all().size)
                """.trimIndent()
            )

        assertThat(checks(PATH, text)).containsExactly(19)
    }

    @Test
    fun `passes a wait of Awaitility and a precondition that only the setup checks`() {
        val text =
            system(
                """
                @BeforeEach
                fun seed() {
                    assertSeeded()
                }

                private fun assertSeeded() {
                    assertThat(orders.all()).isEmpty()
                }

                fun shared() {
                    assertThat(orders.all()).isEmpty()
                }

                @AfterEach
                fun clean() {
                    fun again() {
                        assertCleaned()
                    }
                    again()
                }

                private fun assertCleaned() {
                    assertThat(orders.all()).isEmpty()
                }
                """.trimIndent(),
                """
                await().atMost(Duration.ofSeconds(5)).untilAsserted { assertThat(orders.all()).isNotEmpty() }
                await().until { orders.all().isNotEmpty() }
                shared()
                poller.until { assertThat(orders.all()).isNotEmpty() }
                """.trimIndent()
            )

        assertThat(checks(PATH, text)).containsExactly(17, 37)
    }

    @Test
    fun `reads a helper of the setup through this, an expression body, and an extension, not through a test`() {
        val text =
            system(
                """
                @BeforeEach
                fun seed() = assertSeeded()

                @AfterEach
                fun clean() {
                    this.assertCleaned()
                    with(orders) { assertEmpty() }
                }

                private fun assertSeeded() {
                    assertThat(orders.all()).isEmpty()
                }

                private fun assertCleaned() {
                    assertThat(orders.all()).isEmpty()
                }

                private fun OrderService.assertEmpty() {
                    assertThat(orders.all()).isEmpty()
                }

                private fun assertStored() {
                    assertThat(orders.all()).hasSize(1)
                }
                """.trimIndent(),
                "probe.assertSeeded()\nassertStored()"
            )

        assertThat(checks(PATH, text)).containsExactly(29)
    }

    @Test
    fun `reads a helper of the setup through any number of private helpers`() {
        val text =
            system(
                """
                @BeforeEach
                fun seed() = first()

                private fun first() = second()

                private fun second() = third()

                private fun third() = fourth()

                private fun fourth() {
                    assertThat(orders.all()).isEmpty()
                    fifth()
                }

                private fun fifth() {
                    assertThat(orders.all()).isEmpty()
                }
                """.trimIndent(),
                "orders.add(\"tea\")"
            )

        assertThat(checks(PATH, text)).isEmpty()
    }

    @Test
    fun `reads a private helper of the setup through shared helpers, a setup cycle, and a setup that a setup calls`() {
        val text =
            system(
                """
                @BeforeEach
                fun seed() {
                    left()
                    right()
                }

                private fun left() = both()

                private fun right() = both()

                private fun both() {
                    assertThat(orders.all()).isEmpty()
                }

                @BeforeEach
                fun even() {
                    assertThat(orders.all()).isEmpty()
                    odd()
                }

                private fun odd() {
                    assertThat(orders.all()).isEmpty()
                    even()
                }

                @BeforeEach
                fun start() = ready()

                @BeforeEach
                private fun ready() = steady()

                private fun steady() {
                    assertThat(orders.all()).isEmpty()
                }
                """.trimIndent(),
                "steady()"
            )

        assertThat(checks(PATH, text)).containsExactly(39)
    }

    @Test
    fun `does not read a helper of the setup through a cycle, a self call, a call outside a function, or in public`() {
        val text =
            system(
                """
                @BeforeEach
                fun loop() = ping()

                private fun ping() {
                    assertThat(orders.all()).isEmpty()
                    pong()
                }

                private fun pong() {
                    assertThat(orders.all()).isEmpty()
                    ping()
                }

                @AfterEach
                fun clean() {
                    countDown(3)
                    assertSeeded()
                    visible()
                }

                private fun countDown(n: Int) {
                    assertThat(orders.all()).isEmpty()
                    if (n > 0) countDown(n - 1)
                }

                private val seeded by lazy { assertSeeded() }

                private fun assertSeeded() {
                    assertThat(orders.all()).isEmpty()
                }

                fun visible() {
                    assertThat(orders.all()).isEmpty()
                }
                """.trimIndent(),
                "orders.add(\"tea\")"
            )

        assertThat(checks(PATH, text)).containsExactly(11, 16, 28, 35, 39)
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads the helpers of the setup in time linear in their number when each calls two helpers`() {
        val levels =
            (1 until DEPTH).joinToString("") { level ->
                listOf("x", "y").joinToString("") {
                    "private fun $it$level() {\n    x${level + 1}()\n    y${level + 1}()\n}\n\n"
                }
            }
        val last =
            "private fun x$DEPTH() {\n    assertThat(orders.all()).isEmpty()\n}\n\n" +
                "private fun y$DEPTH() {\n    assertThat(orders.all()).isEmpty()\n}"
        val setups = listOf("a", "b").joinToString("") { "@BeforeEach\nfun $it() {\n    x1()\n    y1()\n}\n\n" }

        val text = system(setups + levels + last, "x$DEPTH()")

        val (found, work) = withCpuTime { checks(PATH, text) }

        assertThat(found).containsExactly(LAST_CHECK)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `follows the values of helpers in time linear in their number when each calls two, also in a cycle`() {
        val levels =
            (1 until DEPTH).joinToString("") { level ->
                listOf("x", "y").joinToString("") { "private fun $it$level() = x${level + 1}() + y${level + 1}()\n\n" }
            }
        val texts =
            listOf("", "x1() + ").map { back ->
                val last = "private fun x$DEPTH() = ${back}orders.all().size\n\n"
                system(levels + last + "private fun y$DEPTH() = orders.all().size", "assertThat(x1()).isEqualTo(1)")
            }

        val (found, work) = withCpuTime { texts.map { checks(PATH, it) } }

        assertThat(found).containsExactly(*texts.map { listOf(line(it, "assertThat(x1())")) }.toTypedArray())
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `gives each helper of a cycle the origins of the whole cycle, whichever helper a check reads first`() {
        val text =
            system(
                """
                private fun ping(n: Int): Int = if (n > 0) pong(n - 1) else 0

                private fun pong(n: Int): Int = ping(n) + orders.all().size

                private fun even(n: Int): Boolean = if (n == 0) true else odd(n - 1)

                private fun odd(n: Int): Boolean = if (n == 0) false else even(n - 1)

                private fun count(n: Int): Int = if (n == 0) orders.all().size else count(n - 1)

                private fun first(): Int = second()

                private fun second(): Int = third() + first()

                private fun third(): Int = first() + client.getForObject("/orders/1", Int::class.java)!!

                private fun delta(): Int = epsilon() + orders.all().size

                private fun epsilon(): Int = zeta()

                private fun zeta(): Int = delta()

                private fun outer(): Int = inner() + ping(1)

                private fun inner(): Int = outer()
                """.trimIndent(),
                """
                assertThat(pong(2)).isEqualTo(1)
                assertThat(ping(2)).isEqualTo(1)
                assertThat(even(4)).isTrue()
                assertThat(count(3)).isEqualTo(1)
                assertThat(second()).isEqualTo(1)
                assertThat(third()).isEqualTo(1)
                assertThat(delta()).isEqualTo(1)
                assertThat(zeta()).isEqualTo(1)
                val total = inner()
                assertThat(total).isEqualTo(1)
                """.trimIndent()
            )
        val reported =
            listOf("pong(2)", "ping(2)", "count(3)", "delta()", "zeta()", "total").map { line(text, "assertThat($it)") }

        assertThat(checks(PATH, text)).containsExactlyElementsOf(reported)
    }

    @Test
    fun `follows the action of a test through helpers in a cycle, and passes a cycle that sends a request`() {
        val cycle = { call: String ->
            system(
                "private fun save(n: Int) {\n    if (n > 0) again(n - 1)\n}\n\n" +
                    "private fun again(n: Int) {\n    $call\n    orders.add(\"tea\")\n    save(n)\n}",
                "save(2)\nassertThat(orders.all()).hasSize(1)"
            )
        }
        val component = cycle("println(n)")
        val request = cycle("client.postForEntity(\"/orders\", \"tea\", String::class.java)")

        val found = listOf(component, request).map { lines(CALLS, mapOf(PATH to it), PATH) }

        assertThat(found).containsExactly(listOf(line(component, "save(2)")), emptyList())
    }

    @Test
    fun `accepts the reason of a gray-box test before or after the word, and not the word alone`() {
        val request = "client.postForEntity(\"/payments\", \"fail\", String::class.java)"
        val body = "$request\nassertThat(orders.all()).isEmpty()"

        assertThat(
            checks(PATH, system("", body, "/** Because no request shows a failed payment, it is gray-box. */\n"))
        ).isEmpty()
        assertThat(
            checks(PATH, system("", body, "/**\n * Gray-box.\n *\n * No request shows a failed payment.\n */\n"))
        ).isEmpty()
        assertThat(checks(PATH, system("", body, "/** Gray-box: no endpoint. */\n"))).isEmpty()
        assertThat(checks(PATH, system("", body, "/** Gray-box: internal. */\n"))).isEmpty()
        assertThat(checks(PATH, system("", body, "/** Gray-box. */\n"))).containsExactly(13)
        assertThat(checks(PATH, system("", body, "/** The tests are gray-box tests. */\n"))).containsExactly(13)
    }

    @Test
    fun `reads a store, a port of a Java file, a property, a context, and a local value without a first value`() {
        val text =
            system(
                """
                @Autowired
                lateinit var mongo: MongoTemplate

                @Autowired
                lateinit var legacy: LegacyOrders

                @Autowired
                lateinit var context: ApplicationContext

                @Autowired
                lateinit var clock: Clock

                private lateinit var stored: List<String>

                private val names = mutableListOf<String>()

                private fun fill() = names.add(orders.all().first()).also { assertThat(names).isNotEmpty() }
                """.trimIndent(),
                """
                assertThat(mongo.getCollection("orders").countDocuments()).isEqualTo(1)
                assertThat(legacy.count()).isEqualTo(1)
                stored = orders.all()
                assertThat(stored).containsExactly("tea")
                assertThat(context.getBean(OrderService::class.java).all()).hasSize(1)
                assertThat(clock.millis()).isPositive()
                val count: Int
                count = orders.all().size
                assertThat(count).isEqualTo(1)
                assertThat(this).isNotNull()
                fill()
                """.trimIndent(),
                "import shop.LegacyOrders\n\n"
            )
        val java =
            mapOf("src/main/java/shop/LegacyOrders.java" to "package shop;\n\npublic interface LegacyOrders {\n}\n")

        assertThat(checks(PATH, text, java)).containsExactly(25, 29, 30, 32, 33, 37)
    }

    @Test
    fun `follows a return of a helper, a lambda without a receiver, and an object of the same file`() {
        val text =
            """
            import org.springframework.web.client.RestClient

            object Probe {
                fun all() = listOf("tea")
            }

            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                private val cached = orders.all()

                private fun names(): List<String> {
                    if (orders.all().isEmpty()) {
                        return emptyList()
                    }
                    return orders.all()
                }

                private fun touch() {
                    orders.add("tea")
                    return
                }

                init {
                    assertThat(orders.all()).isEmpty()
                }

                @Test
                fun `an order adds a line`() {
                    touch()
                    assertThat(touch()).isNotNull()
                    assertThat(names()).hasSize(1)
                    repeat(1) { assertThat(it).isZero() }
                    List(1) { cached -> assertThat(cached).isZero() }
                    assertThat(Pair(orders.all(), Probe.all())).isNotNull()
                    orders.all().forEach {
                        var n = 0
                        val f: () -> Int = { n }
                        assertThat(it).isNotEmpty()
                    }
                    fun local() {
                        assertThat(orders.all()).isNotEmpty()
                    }
                }
            }
            """.trimIndent()

        assertThat(checks(PATH, text)).containsExactly(33, 36, 40, 43)
    }

    @Test
    fun `uses the server only for a test without a level`() {
        val served =
            """
            import org.springframework.boot.test.web.client.TestRestTemplate

            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
            class OrderIntegrationTest {
                @Autowired
                lateinit var orders: OrderService

                @Test
                fun stores() {
                    assertThat(orders.all()).hasSize(1)
                }
            }
            """.trimIndent()
        val path = "src/test/kotlin/OrderIntegrationTest.kt"

        assertThat(checks(path, served)).isEmpty()
        assertThat(checks("src/test/kotlin/OrderTest.kt", served.replace("OrderIntegrationTest", "OrderTest")))
            .containsExactly(10)
    }

    @Test
    fun `reads the steps of Cucumber in a subfolder and a client that only the steps import`() {
        val context =
            """
            package shop

            @CucumberContextConfiguration
            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
            class Context
            """.trimIndent()
        val steps =
            """
            package shop.steps

            import io.cucumber.java.en.When
            import org.springframework.web.client.RestClient
            import shop.Orders

            class OrderSteps(
                private val orders: Orders
            ) {
                @When("the user orders a tea")
                fun theUserOrdersATea() {
                    orders.add("tea")
                }
            }
            """.trimIndent()
        val files =
            mapOf(
                "src/test/kotlin/shop/Context.kt" to context,
                "src/test/kotlin/shop/steps/OrderSteps.kt" to steps,
                "src/main/kotlin/shop/Orders.kt" to "package shop\n\ninterface Orders {\n    fun add(name: String)\n}\n"
            )

        assertThat(lines(CALLS, files, "src/test/kotlin/shop/steps/OrderSteps.kt")).containsExactly(12)
    }

    @Test
    fun `reads a mock only through Mockito, not through another object with a method mock`() {
        val text =
            """
            @SpringBootTest
            class OrderServiceIntegrationTest {
                private val orders = factory.mock(OrderService::class.java)

                @Test
                fun stores() {}
            }
            """.trimIndent()

        assertThat(lines(MOCKS, mapOf(INTEGRATION to text), INTEGRATION)).isEmpty()
    }

    private companion object {
        val CHECKS = JvmSystemCheckThroughBackDoor()
        val CALLS = JvmSystemActionThroughBackDoor()
        val MOCKS = JvmIntegrationTestMocksSubject()
        const val LINEAR_SECONDS = 5L
        const val DEPTH = 40
        const val LAST_CHECK = 410
        const val PATH = "src/test/kotlin/OrderSystemTest.kt"
        const val PATH_UNIT = "src/test/kotlin/PaymentTest.kt"
        const val INTEGRATION = "src/test/kotlin/OrderServiceIntegrationTest.kt"
        const val UNIT = "class PaymentTest {\n    @Test\n    fun adds() {}\n}\n"
        val PRODUCTION =
            mapOf(
                "src/main/kotlin/OrderService.kt" to
                    "interface OrderService {\n    fun all(): List<String>\n\n    fun add(name: String)\n}\n",
                "src/main/kotlin/OrderMapper.kt" to "class OrderMapper {\n    fun toOrder(dto: String) = dto\n}\n",
                "src/main/kotlin/ApiClient.kt" to
                    "import org.springframework.web.client.RestClient\n\n" +
                    "class ApiClient {\n    fun orders() = listOf(\"tea\")\n}\n"
            )
    }
}
