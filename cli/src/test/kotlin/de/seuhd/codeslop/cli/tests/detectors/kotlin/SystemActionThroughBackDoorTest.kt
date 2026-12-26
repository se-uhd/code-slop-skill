package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `back-door-manipulation` reads the action of a system test as the last statement before its last assertion,
 * or as a block that an assertion runs. It reports an action that calls a component when the test does not send a
 * request.
 */
class SystemActionThroughBackDoorTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> =
        RepositoryScan(root, detectors = listOf(JvmSystemActionThroughBackDoor()))
            .scan(PRODUCTION + others + (path to text), listOf(path))
            .errors
            .filter { it.rule == RULE }
            .map { it.line }

    private fun test(body: String): String =
        """
        |class OrderSystemTest {
        |    @Autowired
        |    lateinit var orders: OrderService
        |
        |    @Autowired
        |    lateinit var client: TestRestTemplate
        |
        |    private fun create() = orders.add("tea")
        |
        |    @Test
        |    fun `an order adds a line`() {
        |${body.prependIndent("        ")}
        |    }
        |}
        """.trimMargin()

    @Test
    fun `finds an action through a component, also in a helper, a local variable, or a block of an assertion`() {
        val checked = """assertThat(orders.all()).hasSize(1)"""

        assertThat(lines(PATH, test("orders.add(\"tea\")\n\n$checked"))).containsExactly(12)
        assertThat(lines(PATH, test("create()\n$checked"))).containsExactly(12)
        assertThat(
            lines(PATH, test("val added = orders.add(\"tea\")\nassertThat(added).isNotNull()"))
        ).containsExactly(12)
        assertThat(lines(PATH, test("assertThrows<IllegalStateException> { orders.add(\"\") }"))).containsExactly(12)
        assertThat(lines(PATH, test("orders.add(\"tea\")"))).containsExactly(12)
        assertThat(lines(PATH, test("Thread.yield(); orders.add(\"tea\")"))).containsExactly(12)
        assertThat(lines(PATH, test("when {\n    true -> orders.add(\"tea\")\n}"))).containsExactly(13)
        assertThat(lines(PATH, test("assertThatThrownBy { orders.add(\"\") }.isInstanceOf(Exception::class.java)")))
            .containsExactly(12)
        assertThat(lines(PATH, test("assertThatCode { orders.add(\"tea\") }.doesNotThrowAnyException()")))
            .containsExactly(12)
        val thrown = "assertThatExceptionOfType(IllegalStateException::class.java).isThrownBy { orders.add(\"\") }"
        assertThat(lines(PATH, test(thrown))).containsExactly(12)
    }

    @Test
    fun `reads the action before the last assertion, in an argument, and not in a block of an earlier assertion`() {
        val checked = """assertThat(orders.all()).hasSize(1)"""
        val block = "assertThatCode {\n    orders.add(\"tea\")\n}.doesNotThrowAnyException()"

        assertThat(lines(PATH, test("check(orders.add(\"tea\").isNotEmpty())\n$checked"))).containsExactly(12)
        assertThat(lines(PATH, test("assertThat(orders.all()).isEmpty()\norders.add(\"tea\")\n$checked")))
            .containsExactly(13)
        assertThat(lines(PATH, test("val name = \"tea\"\norders.add(name)\n$checked"))).containsExactly(13)
        assertThat(lines(PATH, test("$block\n$checked"))).containsExactly(12)
    }

    @Test
    fun `reads a block of an assertion as the expression body of a test`() {
        val text =
            """
            class OrderSystemTest {
                @Autowired
                lateinit var orders: OrderService

                @Test
                fun `an empty name fails`() =
                    assertThrows<IllegalStateException> {
                        orders.add("")
                    }
            }
            """.trimIndent()

        assertThat(lines(PATH, text)).containsExactly(7)
    }

    @Test
    fun `passes a request as the action, a preparation before it, a neutral last statement, and a request outside`() {
        val checked = """assertThat(client.getForObject("/orders", Array<String>::class.java)).hasSize(1)"""
        val request = """client.postForEntity("/orders", "tea", String::class.java)"""

        assertThat(lines(PATH, test("orders.add(\"tea\")\n$request\n$checked"))).isEmpty()
        assertThat(lines(PATH, test("orders.add(\"tea\")\n\n$checked"))).isEmpty()
        assertThat(lines(PATH, test("orders.add(\"tea\")\nThread.yield()\nassertThat(orders.all()).hasSize(1)")))
            .isEmpty()
        assertThat(lines(PATH, test("val sent = $request\norders.add(\"tea\")\nassertThat(sent).isNotNull()")))
            .isEmpty()
        assertThat(lines(PATH, test("assertThrows<IllegalStateException> { orders.add($request.body!!) }"))).isEmpty()
        assertThat(lines(PATH, test("listOf(\"tea\").forEach { assertThat(orders.all()).contains(it) }"))).isEmpty()
        assertThat(lines(PATH, test("assertThat(orders.all()).isEmpty()"))).isEmpty()
    }

    @Test
    fun `passes a gray-box test and a test outside the system tests`() {
        val gray =
            test(
                "orders.add(\"tea\")"
            ).replace("    @Test", "    /** A gray-box test, because no request can start the race. */\n    @Test")

        assertThat(lines(PATH, gray)).isEmpty()
        val unit = test("orders.add(\"tea\")").replace("OrderSystemTest", "OrderTest")

        assertThat(lines("src/test/kotlin/OrderTest.kt", unit)).isEmpty()
    }

    @Test
    fun `finds a step When of Cucumber that calls a service, and passes one that sends a request`() {
        val context =
            """
            import org.springframework.web.client.RestClient

            @CucumberContextConfiguration
            @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
            class CucumberConfiguration
            """.trimIndent()
        val steps =
            """
            import io.cucumber.java.en.When

            class OrderSteps(
                private val orders: OrderService,
                private val client: RestClient
            ) {
                @When("the user orders a tea")
                fun theUserOrdersATea() {
                    orders.add("tea")
                }

                @When("the user orders a coffee")
                fun theUserOrdersACoffee() {
                    val id = orders.all().first()
                    client.post().uri("/orders/{id}", id).retrieve()
                }
            }
            """.trimIndent()
        val configuration = mapOf("src/test/kotlin/steps/CucumberConfiguration.kt" to context)

        assertThat(lines("src/test/kotlin/steps/OrderSteps.kt", steps, configuration)).containsExactly(9)
    }

    private companion object {
        const val RULE = "back-door-manipulation"
        const val PATH = "src/test/kotlin/OrderSystemTest.kt"
        val PRODUCTION =
            mapOf(
                "src/main/kotlin/OrderService.kt" to
                    "interface OrderService {\n    fun all(): List<String>\n\n    fun add(name: String): String\n}\n"
            )
    }
}
