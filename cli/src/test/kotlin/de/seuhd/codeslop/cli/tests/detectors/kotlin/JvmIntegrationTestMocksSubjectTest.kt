package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** The names of the class and of its superclass mark an integration test, whose own component must not be a mock. */
class JvmIntegrationTestMocksSubjectTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        header: String,
        member: String
    ): List<Int> {
        val text = "@SpringBootTest\nclass $header {\n    $member\n\n    @Test\n    fun stores() {}\n}\n"
        return Detection(root).lines(JvmIntegrationTestMocksSubject(), "src/test/kotlin/OrderTest.kt", text)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@MockitoBean lateinit var orders: OrderService",
            "@MockBean lateinit var orders: shop.OrderServiceImpl",
            "@MockkBean(relaxed = true) private lateinit var orders: OrderService",
            "private val orders = mock<OrderService>()",
            "private val orders = mockk<shop.OrderService>(relaxed = true)",
            "private val orders = Mockito.mock(OrderService::class.java)",
            "private val orders = mockkClass(OrderService::class)",
            "private val orders: OrderService = mock()",
            "private val orders: shop.OrderService = mockk(relaxed = true)",
            "@Mock @Qualifier(\"shop\") lateinit var orders: OrderService"
        ]
    )
    fun `finds a mock of the integrated component in each form`(member: String) {
        assertThat(lines("OrderServiceIntegrationTest", member)).containsExactly(3)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@MockitoBean lateinit var payments: Payments",
            "@MockitoSpyBean lateinit var orders: OrderService",
            "@Autowired lateinit var orders: OrderService",
            "@Mock fun orders(): OrderService = OrderService()",
            "private val payments: Payments = mock()",
            "private val payments = mock<Payments>()",
            "private val orders: OrderService = OrderService(mock())",
            "private val orders = mock()",
            "private val orders = factory.mock(OrderService::class.java)",
            "private val orders: OrderService = mock(type).let { OrderService(it) }",
            "fun prepare(@Mock payments: Payments) {}\n    private val orders: OrderService = OrderService()"
        ]
    )
    fun `passes a mock of another class, a spy, and the real component`(member: String) {
        assertThat(lines("OrderServiceIntegrationTest", member)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "OrderServiceIT", "OrderServiceITCase", "OrderServiceIntegrationTests",
            "OrderServiceTest : ShopIntegrationTest()", "OrderServiceTest(val port: Int) : shop.DataIntegrationTest()"
        ]
    )
    fun `reads an integration test from the name of the class or of its superclass`(header: String) {
        assertThat(lines(header, MOCK)).containsExactly(3)
    }

    @ParameterizedTest
    @ValueSource(strings = ["OrderServiceTest", "OrderServiceTest : ShopTest()", "SplitTest"])
    fun `passes a test that no name marks as an integration test`(header: String) {
        assertThat(lines(header, MOCK)).isEmpty()
    }

    @Test
    fun `passes a mock of another class in the file, and a mock in a test whose name holds no component`() {
        val second = "}\n\nclass CartTest {\n    $MOCK"

        assertThat(lines("OrderServiceIT", second)).isEmpty()
        assertThat(lines("IntegrationTest", "private val mocks = listOf(mock<Impl>())")).isEmpty()
    }

    @Test
    fun `reports a mock that has an annotation and a call once`() {
        assertThat(lines("OrderServiceIT", "@Mock val orders: OrderService = mock<OrderService>()")).containsExactly(3)
    }

    private companion object {
        const val MOCK = "private val orders = mock<OrderService>()"
    }
}
