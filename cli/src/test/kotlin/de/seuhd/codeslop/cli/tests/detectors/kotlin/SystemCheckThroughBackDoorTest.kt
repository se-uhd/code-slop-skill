package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * `back-door-manipulation` follows the checked value of a system test through its local variables and the helpers
 * of its class and superclasses to a component of the production code or to the database. It passes a value that a
 * request reads, a gray-box test, and the setup.
 */
class SystemCheckThroughBackDoorTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> =
        RepositoryScan(root)
            .scan(PRODUCTION + others + (path to text), listOf(path))
            .errors
            .filter { it.rule == RULE }
            .map { it.line }

    @Test
    fun `finds a value of a service, a local variable that holds it, and a helper that reads it`() {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Autowired
                lateinit var client: TestRestTemplate

                private fun count(): Int = orders.all().size

                @Test
                fun `an order adds a line`() {
                    client.postForEntity("/orders", "tea", String::class.java)
                    val all = orders.all()

                    assertThat(orders.all().single { it == "tea" }).isEqualTo("tea")
                    assertThat(all).hasSize(1)
                    assertThat(count()).isEqualTo(1)
                    assertEquals(1, orders.all().size)
                    assertThrows<IllegalStateException> { orders.add("") }
                    assertThat(client.getForObject("/orders", Array<String>::class.java)).hasSize(1)
                    assertThat(client.getForObject("/orders", Array<String>::class.java)).hasSize(orders.all().size)
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(15, 16, 17, 18, 19)
    }

    @Test
    fun `finds a component of a superclass in another file, also behind this`() {
        val base =
            """
            package shop.system

            import shop.OrderService

            abstract class AbstractShopTest {
                @Autowired
                protected lateinit var orders: OrderService

                protected lateinit var names: List<String>

                protected fun first(): String = names.first()
            }
            """.trimIndent()
        val text =
            """
            package shop.system

            class OrderSystemTest : AbstractShopTest() {
                @Test
                fun `an order adds a line`() {
                    assertThat(this.orders.all()).isNotEmpty()
                    assertThat(first()).isEqualTo("tea")
                    assertThat(names).isNotEmpty()
                }
            }
            """.trimIndent()

        val found =
            lines(
                "src/test/kotlin/shop/system/OrderSystemTest.kt",
                text,
                mapOf(
                    "src/test/kotlin/shop/system/AbstractShopTest.kt" to base,
                    "src/main/kotlin/shop/OrderService.kt" to "package shop\n\ninterface OrderService"
                )
            )

        assertThat(found).containsExactly(6)
    }

    @Test
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `finds a component of a superclass of a superclass, also when two superclasses extend each other`() {
        val shop = "package shop.system\n\nabstract class AbstractShopTest : AbstractBaseTest()\n"
        val base =
            "package shop.system\n\nimport shop.OrderService\n\nabstract class AbstractBaseTest%s {\n" +
                "    @Autowired\n    protected lateinit var orders: OrderService\n}\n"
        val text =
            """
            package shop.system

            class OrderSystemTest : AbstractShopTest() {
                @Test
                fun `an order adds a line`() {
                    assertThat(orders.all()).isNotEmpty()
                }
            }
            """.trimIndent()
        val service = "src/main/kotlin/shop/OrderService.kt" to "package shop\n\ninterface OrderService"

        val found =
            listOf("", " : AbstractShopTest()").map { extends ->
                lines(
                    "src/test/kotlin/shop/system/OrderSystemTest.kt",
                    text,
                    mapOf(
                        "src/test/kotlin/shop/system/AbstractShopTest.kt" to shop,
                        "src/test/kotlin/shop/system/AbstractBaseTest.kt" to base.format(extends),
                        service
                    )
                )
            }

        assertThat(found).containsExactly(listOf(6), listOf(6))
    }

    @Test
    fun `finds the database through a data source, a connection of the driver, and a lambda parameter`() {
        val text =
            """
            import java.sql.DriverManager

            class OrderSystemTest {
                @Autowired
                lateinit var dataSource: DataSource

                private fun count(): Long =
                    dataSource.connection.use { it.createStatement().executeQuery("x").getLong(1) }

                @Test
                fun `an order adds a row`() {
                    assertThat(count()).isEqualTo(1)
                    DriverManager.getConnection("jdbc:x").use { connection ->
                        assertThat(connection.isValid(1)).isTrue()
                    }
                    for (row in listOf(count())) {
                        assertThat(row).isEqualTo(1)
                    }
                    DriverManager.getConnection("jdbc:x").use { connection: Connection ->
                        assertThat(connection.isValid(1)).isTrue()
                    }
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(12, 14, 17, 20)
    }

    @Test
    fun `follows the arguments of a helper and a constructor and the additions to a list`() {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var dataSource: DataSource

                private fun read(connection: Connection): String = connection.toString()

                private fun rows(): List<Row> {
                    val rows = mutableListOf<Row>()
                    dataSource.connection.use { connection ->
                        rows += Row(connection.schema)
                    }
                    return rows
                }

                @Test
                fun `an order adds a row`() {
                    dataSource.connection.use { connection -> assertThat(read(connection)).isEqualTo("x") }
                    assertThat(rows()).hasSize(1)
                    val (first, second) = Pair(dataSource.connection, "x")
                    assertThat(first).isNotNull()
                    assertThat(second).isEqualTo("x")
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(17, 18, 20, 21)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "val (row, _) = dataSource.connection to 1",
            "val [row, _] = dataSource.connection to 1",
            "(val row = first) = dataSource.connection to 1",
            "[val row, val count] = dataSource.connection to 1",
            "for ((row, _) in listOf(dataSource.connection to 1))",
            "for ([row, _] in listOf(dataSource.connection to 1))",
            "for ([val row, val count] in listOf(dataSource.connection to 1))",
            "listOf(dataSource.connection to 1).forEach { (row, _) ->",
            "listOf(dataSource.connection to 1).forEach { [row, _] ->",
            "listOf(dataSource.connection to 1).forEach { [val row, val count] ->",
            "when (val row = dataSource.connection) { else ->"
        ]
    )
    fun `follows a value of a destructuring in each form of Kotlin, and of the subject of a when`(declaration: String) {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var dataSource: DataSource

                @Test
                fun `an order adds a row`() {
                    $declaration
                    assertThat(row).isNotNull()
                    ${if (declaration.endsWith("->")) "}" else ""}
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(8)
    }

    @Test
    fun `follows a property, a reassigned or filled local variable, a lambda parameter, and each form of assertion`() {
        val text =
            """
            import java.sql.DriverManager

            fun rows() = DriverManager.getConnection("jdbc:x").schema

            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                private val first by lazy { orders.all().first() }

                @Test
                fun `an order adds a line`() {
                    var count = 0
                    count = orders.all().size
                    val names = mutableListOf<String>()
                    names.add(orders.all().first())
                    assertThat(first).isEqualTo("tea")
                    assertThat(count).isEqualTo(1)
                    assertThat(names).hasSize(1)
                    orders.all().forEach { assertThat(it).isNotEmpty() }
                    assertTrue(orders.all().isNotEmpty())
                    assertThatExceptionOfType(IllegalStateException::class.java).isThrownBy { orders.add("") }
                    assertThat(rows()).isEqualTo("shop")
                    assertThat(JdbcTemplate(dataSource()).queryForObject("x", Int::class.java)).isEqualTo(1)
                    for ((name, _) in listOf(orders.all().first() to 1)) {
                        assertThat(name).isNotEmpty()
                    }
                }
            }
            """.trimIndent()

        assertThat(
            lines("src/test/kotlin/OrderSystemTest.kt", text)
        ).containsExactly(17, 18, 19, 20, 21, 22, 23, 24, 26)
    }

    @Test
    fun `follows a helper with one return, a helper with an expression body, helpers that call each other, and JDBC`() {
        val text =
            """
            fun twice(count: Int) = count + count

            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                private fun size(): Int {
                    return orders.all().size
                }

                private fun even(n: Int): Boolean = if (n == 0) orders.all().isEmpty() else odd(n - 1)

                private fun odd(n: Int): Boolean = n != 0 && even(n - 1)

                @Test
                fun `an order adds a line`() {
                    assertThat(twice(orders.all().size)).isEqualTo(2)
                    assertThat(size()).isEqualTo(1)
                    val template = JdbcTemplate(DriverManagerDataSource("jdbc:x"))
                    assertThat(template.queryForObject("x", Int::class.java)).isEqualTo(1)
                    assertThat(even(2)).isTrue()
                    assertThat(odd(1)).isFalse()
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(17, 18, 20, 21, 22)
    }

    @Test
    fun `reads an assertion of an expression body and the local variables of the innermost function`() {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Autowired
                lateinit var client: TestRestTemplate

                @Test
                fun `an order adds a line`() =
                    assertThat(orders.all()).hasSize(1)

                @Test
                fun `an order has a name`() {
                    val names = client.getForObject("/orders", Array<String>::class.java)!!.toList()
                    fun check() {
                        val names = orders.all()
                        assertThat(names).contains("tea")
                    }
                    check()
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).containsExactly(10, 17)
    }

    @Test
    fun `passes the type of a local variable, a named argument, earlier statements, and a function of another class`() {
        val client =
            "package shop\n\nimport org.springframework.web.client.RestClient\n\nclass OrderResponse\n"
        val text =
            """
            import shop.OrderResponse

            class Stock(
                private val dataSource: DataSource
            ) {
                fun rows(): Long = dataSource.connection.use { it.createStatement().executeQuery("x").getLong(1) }
            }

            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Test
                fun `an order adds a line`() {
                    val all: List<OrderResponse> = orders.all()
                    assertThat(all).hasSize(1)
                    for (line: OrderResponse in orders.all()) {
                        assertThat(line).isNotNull()
                    }
                    var count = 0
                    val total = Total(count = orders.all().size)
                    val copy = all
                    count = 1
                    assertThat(count).isEqualTo(1)
                    assertThat(copy).hasSize(1)
                    assertThat(rows()).isEqualTo(1)
                    val cached: OrderResponse by lazy { orders.all().first() }
                    assertThat(cached).isNotNull()
                    orders.all().forEach { name: kotlin.String -> assertThat(String::class).isNotNull() }
                }
            }
            """.trimIndent()

        val found =
            lines(
                "src/test/kotlin/OrderSystemTest.kt",
                text,
                mapOf("src/main/kotlin/shop/OrderClient.kt" to client)
            )

        assertThat(found).containsExactly(16, 18, 25, 28)
    }

    @Test
    fun `passes a value that also comes from a request, through a link, a client type, or a file of requests`() {
        val requests =
            "package shop\n\nimport org.springframework.web.client.RestClient\n\nclass Requests {\n" +
                "    fun count() = 1\n}\n"
        val text =
            """
            import shop.Requests

            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                lateinit var requests: Requests

                lateinit var client: TestRestTemplate

                @Test
                fun `an order adds a line`() {
                    assertThat(Pair(orders.all(), mockMvc.perform(get("/orders")))).isNotNull()
                    assertThat(Pair(orders.all(), RestTemplate().headForHeaders("/orders"))).isNotNull()
                    assertThat(Pair(orders.all(), client.headForHeaders("/orders"))).isNotNull()
                    assertThat(Pair(orders.all(), requests.count())).isNotNull()
                    assertThat(Pair(orders.all(), Requests().count())).isNotNull()
                }
            }
            """.trimIndent()

        val found =
            lines(
                "src/test/kotlin/OrderSystemTest.kt",
                text,
                mapOf("src/test/kotlin/shop/Requests.kt" to requests)
            )

        assertThat(found).isEmpty()
    }

    @Test
    fun `passes the setup, a gray-box test, a mock, the seed data, and a component of the tests`() {
        val text =
            """
            /** The system tests of orders. */
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @MockitoBean
                lateinit var payments: OrderService

                @Autowired
                lateinit var cleaner: Cleaner

                @Autowired
                lateinit var client: TestRestTemplate

                @BeforeEach
                fun clean() {
                    assertThat(orders.all()).isEmpty()
                }

                @Given("no order")
                fun noOrder() {
                    assertThat(orders.all()).isEmpty()
                }

                /** A gray-box test, because no request shows the internal count. */
                @Test
                fun `an order adds a line`() {
                    assertThat(orders.all()).hasSize(1)
                }

                @Test
                fun `a payment adds a line`() {
                    seeds.load(orders.all())
                    client.postForEntity("/payments", "tea", String::class.java)
                    assertThat(payments.all()).hasSize(1)
                    assertThat(cleaner.cleaned()).isTrue()
                    assertThat(orders).isNotNull()
                }
            }
            """.trimIndent()
        val cleaner = "class Cleaner {\n    fun cleaned() = true\n}\n"

        val found =
            lines("src/test/kotlin/OrderSystemTest.kt", text, mapOf("src/test/kotlin/Cleaner.kt" to cleaner))

        assertThat(found).isEmpty()
    }

    @Test
    fun `passes each test of a class whose KDoc names gray-box tests`() {
        val text =
            """
            /** The tests are grey box tests, because no request can reach the state. */
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Test
                fun `an order adds a line`() {
                    assertThat(orders.all()).hasSize(1)
                }
            }
            """.trimIndent()

        assertThat(lines("src/test/kotlin/OrderSystemTest.kt", text)).isEmpty()
    }

    @Test
    fun `passes a test whose KDoc has the word gray-box and a reason, and no test whose KDoc names its back door`() {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Autowired
                lateinit var dataSource: DataSource

                @Test
                fun `an order adds a line`() {
                    assertThat(orders.all()).hasSize(1)
                    assertThat(dataSource.connection.schema).isEqualTo("shop")
                }
            }
            """.trimIndent()
        val path = "src/test/kotlin/OrderSystemTest.kt"

        val own = text.replace("    @Test", "    /** Gray-box, because the schema has no API. */\n    @Test")

        assertThat(lines(path, "/** A gray-box test, because no request\n * shows the schema. */\n$text")).isEmpty()
        assertThat(lines(path, own)).isEmpty()
        assertThat(lines(path, "/** The tests are gray-box tests. */\n$text")).containsExactly(11, 12)
        assertThat(lines(path, "/** A gray-box test. */\n$text")).containsExactly(11, 12)
        assertThat(
            lines(path, "/** It reads the [OrderService] and the tables with SQL. */\n$text")
        ).containsExactly(11, 12)
    }

    @Test
    fun `reads a system test by its folder, by its port and its client, and not by a folder of a package`() {
        val check =
            """
            @Test
            fun `an order adds a line`() {
                assertThat(orders.all()).hasSize(1)
            }
            """.trimIndent().prependIndent("    ")
        val member = "    @Autowired\n    lateinit var orders: OrderService\n\n"
        val plain = "class OrderTest {\n$member$check\n}\n"
        val served =
            "import org.springframework.boot.test.web.client.TestRestTemplate\n\n" +
                "@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)\n$plain"
        val mocked = served.replace("RANDOM_PORT", "MOCK")
        val quiet = served.substringAfter("\n\n")
        val production = mapOf("src/main/kotlin/shop/system/Clock.kt" to "class Clock")

        assertThat(lines("src/test/kotlin/system/OrderTest.kt", plain)).containsExactly(7)
        assertThat(lines("src/test/kotlin/shop/systemtest/OrderTest.kt", plain)).containsExactly(7)
        assertThat(lines("src/test/kotlin/OrderTest.kt", served)).containsExactly(10)
        assertThat(lines("src/test/kotlin/OrderTest.kt", mocked)).isEmpty()
        assertThat(lines("src/test/kotlin/OrderTest.kt", quiet)).isEmpty()
        assertThat(lines("src/test/kotlin/OrderTest.kt", plain)).isEmpty()
        assertThat(lines("src/test/kotlin/shop/system/OrderTest.kt", plain, production)).isEmpty()
    }

    @Test
    fun `reads a step of Cucumber next to a context that serves the application on a port`() {
        val context =
            """
            import org.springframework.web.client.RestClient

            @CucumberContextConfiguration
            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
            class CucumberConfiguration
            """.trimIndent()
        val steps =
            """
            import io.cucumber.java.en.Then

            class OrderSteps(
                private val orders: OrderService
            ) {
                @Then("the order has a line")
                fun theOrderHasALine() {
                    assertThat(orders.all()).hasSize(1)
                }
            }
            """.trimIndent()
        val configuration = mapOf("src/test/kotlin/steps/CucumberConfiguration.kt" to context)

        val quiet = mapOf("src/test/kotlin/steps/CucumberConfiguration.kt" to context.substringAfter("\n\n"))
        val mocked = mapOf("src/test/kotlin/steps/CucumberConfiguration.kt" to context.replace("DEFINED_PORT", "MOCK"))

        assertThat(lines("src/test/kotlin/steps/OrderSteps.kt", steps, configuration)).containsExactly(8)
        assertThat(lines("src/test/kotlin/steps/OrderSteps.kt", steps)).isEmpty()
        assertThat(lines("src/test/kotlin/steps/OrderSteps.kt", steps, quiet)).isEmpty()
        assertThat(lines("src/test/kotlin/steps/OrderSteps.kt", steps, mocked)).isEmpty()
    }

    private companion object {
        const val RULE = "back-door-manipulation"
        val PRODUCTION =
            mapOf(
                "src/main/kotlin/OrderService.kt" to
                    "interface OrderService {\n    fun all(): List<String>\n\n    fun add(name: String)\n}\n"
            )
    }
}
