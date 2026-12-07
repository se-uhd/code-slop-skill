package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The edges of the rules of the levels of the tests. A level comes from a name, a tag, a folder, or the KDoc, and a
 * value comes from a response, a client of the production code, a store, a port, or a property. A wait and a
 * precondition of the setup check nothing.
 */
class LevelEdgesTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        rule: String,
        files: Map<String, String>,
        path: String
    ): List<Int> =
        RepositoryScan(root)
            .scan(PRODUCTION + files, listOf(path))
            .errors
            .filter { it.rule == rule }
            .map { it.line }

    private fun checks(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> = lines(CHECKS, others + (path to text), path)

    private fun starts(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> = lines(STARTS, others + (path to text), path)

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
    fun `reads a helper of the setup through four private helpers and not through five`() {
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

        assertThat(checks(PATH, text)).containsExactly(22)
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
        assertThat(checks(PATH, system("", body, "/** Gray-box: internal. */\n"))).containsExactly(13)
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
    fun `reads no level from a stem of the production code, and reads the tags, the source sets, and the KDoc`() {
        val spring = "@SpringBootTest\nclass %s {\n    @Test\n    fun adds() {}\n}\n"
        val production =
            mapOf("src/main/kotlin/shop/Kinds.kt" to "package shop\n\nclass PaymentSystem\n\nclass UnitPrice\n")

        assertThat(
            starts(
                "src/test/kotlin/shop/PaymentSystemTest.kt",
                "package shop\n\n" + spring.format("PaymentSystemTest"),
                production
            )
        ).containsExactly(3)
        val priced = "package shop\n\n" + spring.format("UnitPriceSystemTest")
        assertThat(starts("src/test/kotlin/shop/UnitPriceSystemTest.kt", priced, production)).isEmpty()
        val documented = "/** The integration test of the payments. */\n" + spring.format("PaymentTest")
        assertThat(starts(PATH_UNIT, documented)).isEmpty()
        assertThat(starts(PATH_UNIT, "@Tag(\"integration\")\n" + spring.format("PaymentTest"))).isEmpty()
        assertThat(starts("src/intTest/kotlin/PaymentTest.kt", spring.format("PaymentTest"))).isEmpty()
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
    fun `starts Spring through a composed annotation, a slice, a nested test, and the superclass of a superclass`() {
        val composed = "package shop\n\n@SpringBootTest\nannotation class ApplicationTest\n"
        val tested = "package shop\n\n@ApplicationTest\nclass OrderTest {\n    @Test\n    fun adds() {}\n}\n"
        val nested =
            """
            @SpringBootTest
            class PaymentTest {
                @Nested
                inner class Adding {
                    @Test
                    fun adds() {}
                }
            }
            """.trimIndent()
        val chain =
            mapOf(
                "src/test/kotlin/Base.kt" to "@SpringBootTest\nabstract class Base\n",
                "src/test/kotlin/Middle.kt" to "abstract class Middle : Base()\n"
            )
        val both =
            """
            @SpringBootTest
            class PaymentTest {
                @Test
                fun adds() {
                    DriverManager.getConnection("x")
                }
            }
            """.trimIndent()

        assertThat(
            starts(
                "src/test/kotlin/shop/OrderTest.kt",
                tested,
                mapOf("src/test/kotlin/shop/ApplicationTest.kt" to composed)
            )
        ).containsExactly(3)
        assertThat(starts(PATH_UNIT, nested)).containsExactly(1)
        assertThat(listOf("JsonTest", "RestClientTest").map { starts(PATH_UNIT, "@$it\n$UNIT") })
            .allSatisfy { assertThat(it).containsExactly(1) }
        assertThat(starts(PATH_UNIT, UNIT.replace("class PaymentTest", "class PaymentTest : Middle()"), chain))
            .containsExactly(1)
        assertThat(starts(PATH_UNIT, UNIT.replace("class PaymentTest", "class PaymentTest : Unknown()"))).isEmpty()
        assertThat(starts(PATH_UNIT, "@ExtendWith\n$UNIT")).isEmpty()
        assertThat(starts(PATH_UNIT, both)).containsExactly(1)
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
        const val CHECKS = "system-test-checks-back-door"
        const val CALLS = "system-test-calls-back-door"
        const val STARTS = "unit-test-starts-infrastructure"
        const val MOCKS = "integration-test-mocks-subject"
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
