package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The variation of `neverfail-test` for an integration test that mocks its subject, and the variations of
 * `back-door-manipulation` for a system test, read the level of a test from the names of its class, its superclasses,
 * and its file, from its tags, from the first sentence of its KDoc, and from its folders.
 */
class TestLevelsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        rule: String,
        path: String,
        text: String,
        others: Map<String, String> = emptyMap(),
        config: Config = Config.EMPTY
    ): List<Int> =
        RepositoryScan(root, config)
            .scan(others + (path to text), listOf(path))
            .errors
            .filter { it.rule == rule }
            .map { it.line }

    @Test
    fun `finds a mock of the integrated component in each form, and passes another mock or a spy`() {
        val mocks =
            listOf(
                "@MockitoBean lateinit var orders: OrderService",
                "@MockBean lateinit var orders: shop.OrderServiceImpl",
                "@MockkBean lateinit var orders: OrderService",
                "private val orders = mock<OrderService>()",
                "private val orders = mockk<OrderService>(relaxed = true)",
                "private val orders = Mockito.mock(OrderService::class.java)",
                "private val orders: OrderService = mock()",
                "private val orders: OrderService = mockk(relaxed = true)",
                "private val orders: OrderService = Mockito.mock()",
                "private val all: Orders = mock<OrderService>()"
            )

        assertThat(mocks.map { lines(MOCKS, INTEGRATION_PATH, integration(it)) }).allSatisfy {
            assertThat(it).containsExactly(3)
        }
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("private val payments: Payments = mock()"))).isEmpty()
        val real = listOf("OrderService(mock())", "mock(type).let { OrderService(it) }", "mock() ?: OrderService()")
        val late = "private lateinit var orders: OrderService\n    private val all = mock(type).let { Payments(it) }"
        assertThat((real.map { "private val orders: OrderService = $it" } + late).map(::integration))
            .allSatisfy { assertThat(lines(MOCKS, INTEGRATION_PATH, it)).isEmpty() }
        val outside = "val orders = mock<OrderService>()\n\n" + integration("")
        assertThat(lines(MOCKS, INTEGRATION_PATH, outside)).isEmpty()
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("@MockitoBean lateinit var payments: Payments")))
            .isEmpty()
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("@MockitoSpyBean lateinit var orders: OrderService")))
            .isEmpty()
        val unit = integration("private val orders = mock<OrderService>()").replace("IntegrationTest", "Test")
        assertThat(lines(MOCKS, PATH, unit)).isEmpty()
        val unnamed = subject("IntegrationTest", "private val mocks = listOf(mock<Test>(), mock<Impl>())")
        assertThat(lines(MOCKS, "src/test/kotlin/IntegrationTest.kt", unnamed)).isEmpty()
    }

    @Test
    fun `reads the level from the file name, a superclass, a folder, a tag, and the first sentence of the KDoc`() {
        val text = subject("OrderServiceTest", "private val orders = mock<OrderService>()")
        val base = mapOf("src/test/kotlin/ShopIntegrationTest.kt" to "abstract class ShopIntegrationTest\n")
        val extending = text.replace("OrderServiceTest", "OrderServiceTest : ShopIntegrationTest()")
        val first = "/** The integration test of the orders. */\n$text"
        val second = "/** The orders of a shop. The integration test is in another file. */\n$text"

        assertThat(lines(MOCKS, PATH, text)).isEmpty()
        assertThat(lines(MOCKS, "src/test/kotlin/OrderIntegrationTest.kt", text)).containsExactly(3)
        assertThat(lines(MOCKS, PATH, extending, base)).containsExactly(3)
        assertThat(lines(MOCKS, "src/integrationTest/kotlin/OrderTest.kt", text)).containsExactly(3)
        assertThat(lines(MOCKS, PATH, "@Tag(\"integration\")\n$text")).containsExactly(4)
        assertThat(lines(MOCKS, PATH, first)).containsExactly(4)
        assertThat(lines(MOCKS, PATH, second)).isEmpty()
    }

    @Test
    fun `takes a test with the level unit and another level as a unit test`() {
        val integration = integration("private val orders = mock<OrderService>()")

        assertThat(lines(MOCKS, INTEGRATION_PATH, "@Tag(\"integration\")\n$integration")).containsExactly(4)
        assertThat(lines(MOCKS, INTEGRATION_PATH, "@Tag(\"unit\")\n$integration")).isEmpty()
        assertThat(lines(CHECKS, "src/test/kotlin/OrderSystemTest.kt", system("OrderSystemTest"), SERVICE))
            .containsExactly(7)
        assertThat(lines(CHECKS, "src/test/kotlin/unit/OrderSystemTest.kt", system("OrderSystemTest"), SERVICE))
            .isEmpty()
    }

    @Test
    fun `reads the level in a class name only after the name of a production class`() {
        val production = SERVICE + ("src/main/kotlin/Kinds.kt" to "class PaymentSystem\n\nclass UnitPrice\n")
        val payment = "src/test/kotlin/PaymentSystemTest.kt"

        assertThat(lines(CHECKS, payment, system("PaymentSystemTest"), SERVICE)).containsExactly(7)
        assertThat(lines(CHECKS, payment, system("PaymentSystemTest"), production)).isEmpty()
        assertThat(
            lines(CHECKS, "src/test/kotlin/UnitPriceSystemTest.kt", system("UnitPriceSystemTest"), production)
        ).containsExactly(7)
    }

    private fun system(name: String): String =
        """
        class $name {
            @Autowired
            lateinit var orders: OrderService

            @Test
            fun stores() {
                assertThat(orders.all()).hasSize(1)
            }
        }
        """.trimIndent()

    private fun integration(member: String): String = subject("OrderServiceIntegrationTest", member)

    private fun subject(
        name: String,
        member: String
    ): String = "@SpringBootTest\nclass $name {\n    $member\n\n    @Test\n    fun stores() {}\n}\n"

    private companion object {
        const val MOCKS = "neverfail-test"
        const val CHECKS = "back-door-manipulation"
        const val PATH = "src/test/kotlin/OrderTest.kt"
        const val INTEGRATION_PATH = "src/test/kotlin/OrderServiceIntegrationTest.kt"
        val SERVICE =
            mapOf("src/main/kotlin/OrderService.kt" to "interface OrderService {\n    fun all(): List<String>\n}\n")
    }
}
