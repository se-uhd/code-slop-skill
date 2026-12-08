package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `unit-test-starts-infrastructure`, `integration-test-mocks-subject`, and `controller-test-mocks-services` read the
 * level of a test from the names of its class, its superclasses, and its file, and from its folders.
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

    private fun starts(
        path: String,
        text: String,
        others: Map<String, String> = emptyMap()
    ): List<Int> = lines(STARTS, path, text, others)

    @Test
    fun `finds a unit test that starts the application, a container, a database, or a server`() {
        val starts =
            listOf(
                "@SpringBootTest",
                "@DataJpaTest",
                "@ExtendWith(SpringExtension::class)",
                "@Testcontainers",
                "@ContextConfiguration(classes = [Shop::class])"
            )
        val calls =
            listOf(
                "SpringApplication.run(Shop::class.java)",
                "runApplication<Shop>()",
                "DriverManager.getConnection(\"jdbc:x\")",
                "EmbeddedDatabaseBuilder().build()"
            )

        assertThat(starts.map { starts(PATH, "$it\n${unit("")}") }).allSatisfy { assertThat(it).containsExactly(1) }
        assertThat(calls.map { starts(PATH, unit(it)) }).allSatisfy { assertThat(it).containsExactly(4) }
        assertThat(starts(PATH, "import org.springframework.boot.runApplication\n\n${unit("runApplication<Shop>()")}"))
            .containsExactly(6)
        assertThat(
            starts(PATH, "import org.testcontainers.containers.PostgreSQLContainer\n\n${unit("PostgreSQLContainer()")}")
        ).containsExactly(6)
        val field = unit("").replace("    @Test", "    @Container\n    val db = db()\n\n    @Test")
        assertThat(starts(PATH, "import org.testcontainers.junit.jupiter.Container\n\n$field")).containsExactly(4)
    }

    @Test
    fun `names a server of the application on a port that no client of the test reads`() {
        val served = "@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)\n${unit("")}"

        val errors = RepositoryScan(root).scan(mapOf(PATH to served)).errors.filter { it.rule == STARTS }

        assertThat(errors).singleElement().matches { it.line == 1 && "server" in it.message }
        assertThat(RepositoryScan(root).scan(mapOf(PATH to "@SpringBootTest\n${unit("")}")).errors)
            .singleElement()
            .matches { "server" !in it.message }
    }

    @Test
    fun `finds the start through a superclass of another file at the line of the class`() {
        val base = "package shop\n\n@SpringBootTest\nabstract class AbstractShop\n"
        val text = "package shop\n\nclass OrderTest : AbstractShop() {\n    @Test\n    fun adds() {}\n}\n"

        assertThat(starts(PATH, text, mapOf("src/test/kotlin/AbstractShop.kt" to base))).containsExactly(3)
    }

    @Test
    fun `passes a test of another level, a web layer, a server with a client, and a class without tests`() {
        val spring = "@SpringBootTest\n${unit("")}"
        val integration = spring.replace("OrderTest", "OrderIntegrationTest")
        val base = "@SpringBootTest\nabstract class AbstractShopIntegrationTest\n"
        val subclass = unit("").replace("class OrderTest", "class OrderTest : AbstractShopIntegrationTest()")
        val served =
            "import org.springframework.web.client.RestClient\n\n" +
                "@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)\n${unit("")}"

        assertThat(starts("src/test/kotlin/OrderIntegrationTest.kt", integration)).isEmpty()
        assertThat(starts("src/test/kotlin/integration/OrderTest.kt", spring)).isEmpty()
        assertThat(starts("src/integrationTest/kotlin/OrderTest.kt", spring)).isEmpty()
        assertThat(starts("src/test/kotlin/OrderIT.kt", spring.replace("OrderTest", "OrderIT"))).isEmpty()
        assertThat(starts("src/test/kotlin/e2e/OrderTest.kt", spring)).isEmpty()
        assertThat(starts(PATH, subclass, mapOf("src/test/kotlin/AbstractShopIntegrationTest.kt" to base))).isEmpty()
        assertThat(starts(PATH, "@WebMvcTest(OrderController::class)\n${unit("")}")).isEmpty()
        assertThat(starts(PATH, served)).isEmpty()
        assertThat(starts(PATH, "@SpringBootTest\nclass OrderTest {\n    fun adds() {}\n}\n")).isEmpty()
        assertThat(starts(PATH, "@ExtendWith(MockitoExtension::class)\n${unit("")}")).isEmpty()
        assertThat(starts(PATH, unit("shop.runApplication()"))).isEmpty()
        assertThat(starts(PATH, unit("val server = HttpServer.create(InetSocketAddress(0), 0)"))).isEmpty()
    }

    @Test
    fun `reads Unit in a name or a folder as a unit test, also in a folder that names another level`() {
        val spring = "@SpringBootTest\n${unit("")}"
        val production = mapOf("src/main/kotlin/integration/Order.kt" to "class Order")

        assertThat(starts("src/test/kotlin/integration/OrderUnitTest.kt", spring)).containsExactly(1)
        assertThat(starts("src/test/kotlin/unit/OrderIntegrationTest.kt", spring)).containsExactly(1)
        assertThat(starts("src/test/kotlin/integration/OrderTest.kt", spring, production)).containsExactly(1)
    }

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

    @Test
    fun `finds a controller test with MockMvc and a mock only where the repository follows the convention`() {
        val text =
            """
            @WebMvcTest(OrderController::class)
            class OrderControllerTest {
                @Autowired
                lateinit var mockMvc: MockMvc

                @MockitoBean lateinit var orders: OrderService

                @Test
                fun lists() {}
            }
            """.trimIndent()
        val following = Config(mapOf("tests" to mapOf("conventions" to listOf(CONTROLLER))))
        val path = "src/test/kotlin/OrderControllerTest.kt"
        val service = mapOf("src/main/kotlin/OrderService.kt" to "interface OrderService\nclass OrderController\n")
        val reactive =
            text
                .replace("@WebMvcTest", "@WebFluxTest")
                .replace("MockMvc", "WebTestClient")
                .replace("@MockitoBean", "@MockkBean")
        val decoder = text.replace("orders: OrderService", "decoder: JwtDecoder")
        val plain = text.replace("MockMvc", "Client").replace("@WebMvcTest(OrderController::class)\n", "")
        val integration = text.replace("OrderControllerTest", "OrderControllerIntegrationTest")

        assertThat(lines(CONTROLLER, path, text, service, following)).containsExactly(6)
        assertThat(lines(CONTROLLER, path, reactive, service, following)).containsExactly(6)
        assertThat(lines(CONTROLLER, path, text, service)).isEmpty()
        assertThat(lines(CONTROLLER, path, decoder, service, following)).isEmpty()
        assertThat(lines(CONTROLLER, path, text.replace("@MockitoBean ", ""), service, following)).isEmpty()
        assertThat(lines(CONTROLLER, path, plain, service, following)).isEmpty()
        assertThat(lines(CONTROLLER, path, integration, service, following)).isEmpty()
    }

    private fun unit(statement: String): String =
        "class OrderTest {\n    @Test\n    fun adds() {\n        $statement\n    }\n}\n"

    private fun integration(member: String): String = subject("OrderServiceIntegrationTest", member)

    private fun subject(
        name: String,
        member: String
    ): String = "@SpringBootTest\nclass $name {\n    $member\n\n    @Test\n    fun stores() {}\n}\n"

    private companion object {
        const val STARTS = "unit-test-starts-infrastructure"
        const val MOCKS = "integration-test-mocks-subject"
        const val CONTROLLER = "controller-test-mocks-services"
        const val PATH = "src/test/kotlin/OrderTest.kt"
        const val INTEGRATION_PATH = "src/test/kotlin/OrderServiceIntegrationTest.kt"
    }
}
