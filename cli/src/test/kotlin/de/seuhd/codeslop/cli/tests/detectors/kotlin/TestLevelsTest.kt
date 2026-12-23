package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The variation of `neverfail-test` for an integration test that mocks its subject reads the level of a test from the
 * names of its class, its superclasses, and its file, and from its folders.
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
                "private val orders = Mockito.mock(OrderService::class.java)"
            )

        assertThat(mocks.map { lines(MOCKS, INTEGRATION_PATH, integration(it)) }).allSatisfy {
            assertThat(it).containsExactly(3)
        }
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("private val orders: OrderService = mock()"))).isEmpty()
        val outside = "val orders = mock<OrderService>()\n\n" + integration("")
        assertThat(lines(MOCKS, INTEGRATION_PATH, outside)).isEmpty()
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("@MockitoBean lateinit var payments: Payments")))
            .isEmpty()
        assertThat(lines(MOCKS, INTEGRATION_PATH, integration("@MockitoSpyBean lateinit var orders: OrderService")))
            .isEmpty()
        val unit = integration("private val orders = mock<OrderService>()").replace("IntegrationTest", "Test")
        assertThat(lines(MOCKS, PATH, unit)).isEmpty()
        assertThat(lines(MOCKS, "src/test/kotlin/IntegrationTest.kt", subject("IntegrationTest", "mock<Test>()")))
            .isEmpty()
    }

    private fun unit(statement: String): String =
        "class OrderTest {\n    @Test\n    fun adds() {\n        $statement\n    }\n}\n"

    private fun integration(member: String): String = subject("OrderServiceIntegrationTest", member)

    private fun subject(
        name: String,
        member: String
    ): String = "@SpringBootTest\nclass $name {\n    $member\n\n    @Test\n    fun stores() {}\n}\n"

    private companion object {
        const val MOCKS = "neverfail-test"
        const val PATH = "src/test/kotlin/OrderTest.kt"
        const val INTEGRATION_PATH = "src/test/kotlin/OrderServiceIntegrationTest.kt"
    }
}
