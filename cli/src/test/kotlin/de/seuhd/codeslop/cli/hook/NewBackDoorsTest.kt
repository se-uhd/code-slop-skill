package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** `workaround` reports a change that gives a system test in Kotlin another component or a database (ADR 036). */
class NewBackDoorsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun test(vararg members: String): String =
        "import org.junit.jupiter.api.Test\nimport org.springframework.jdbc.core.JdbcTemplate\n\nclass OrderTest {\n" +
            members.joinToString("") { "    $it\n" } +
            "\n    @Test\n    fun stores() {\n        assertThat(client.get(\"/orders\")).isEqualTo(ORDERS)\n    }\n}\n"

    private fun kinds(vararg paths: String): List<Pair<String, String>> =
        Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD"))
            .issues(paths.toList())
            .map { it.path to it.kind }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "@Autowired lateinit var orders: OrderService",
            "@MockitoSpyBean lateinit var orders: OrderService",
            "@MockkSpyBean lateinit var orders: OrderService",
            "private val database = JdbcTemplate(source)",
            "private val connection = DriverManager.getConnection(url)",
            "@PersistenceContext lateinit var entities: EntityManager",
            "@Autowired lateinit var restaurants: RestaurantService",
            "private val database = NamedParameterJdbcTemplate(source)",
            "private fun stored() = orderService.all()",
            "private fun stored() = orderRepository\n        .findAll()"
        ]
    )
    fun `reports a system test that gets another component or a database`(member: String) {
        repository.write(SYSTEM, test("@Autowired lateinit var users: UserService"))
        repository.commit()
        repository.write(SYSTEM, test("@Autowired lateinit var users: UserService", member))

        assertThat(kinds(SYSTEM)).containsExactly(SYSTEM to "new-back-door")
    }

    @Test
    fun `reports a new system test with a component by its name or its folder, and no test of another level`() {
        repository.write("README.md", "# Shop\n")
        repository.commit()
        val system =
            listOf(SYSTEM, "src/test/kotlin/shop/tests/system/OrderTest.kt", "src/systemTest/kotlin/OrderTest.kt")
        val other = "src/test/kotlin/shop/system/ClockTest.kt"
        system.forEach { repository.write(it, test(COMPONENT)) }
        repository.write(other, test(COMPONENT))

        assertThat(kinds(other, *system.toTypedArray()))
            .containsExactlyInAnyOrderElementsOf(system.map { it to "new-back-door" })
    }

    @Test
    fun `passes a system test that keeps, replaces, or loses a component, or names one only in a comment`() {
        val paths = (1..4).map { "src/test/kotlin/Order${it}SystemTest.kt" }
        paths.forEach { repository.write(it, test(COMPONENT)) }
        repository.commit()
        repository.write(paths[0], test(COMPONENT, "private val port = 8080"))
        repository.write(paths[1], test("@Autowired lateinit var users: UserService"))
        repository.write(paths[2], test())
        repository.write(paths[3], test(COMPONENT, "// @Autowired lateinit var users: UserService"))

        assertThat(kinds(*paths.toTypedArray())).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "TestRestTemplate",
            "RestTemplateBuilder",
            "RestOperations",
            "RestClient",
            "RestTestClient",
            "WebTestClient",
            "ShopWebTestClient",
            "MockMvc"
        ]
    )
    fun `passes a system test that gets a client for its requests`(client: String) {
        repository.write(SYSTEM, test())
        repository.commit()
        repository.write(SYSTEM, test("@Autowired\n    private lateinit var client: $client"))

        assertThat(kinds(SYSTEM)).isEmpty()
    }

    @Test
    fun `passes a system test that starts threads with an executor service`() {
        repository.write(SYSTEM, test())
        repository.commit()
        repository.write(SYSTEM, test("private fun race() = executorService.submit { client.post(ORDER) }"))

        assertThat(kinds(SYSTEM)).isEmpty()
    }

    @Test
    fun `passes a renamed system test, and reports another one that gets a component in the same change`() {
        val other = "src/test/kotlin/UserSystemTest.kt"
        repository.write(SYSTEM, test(COMPONENT))
        repository.write(other, test())
        repository.commit()
        val renamed = "src/test/kotlin/CartSystemTest.kt"
        repository.write(renamed, test(COMPONENT))
        repository.write(other, test(COMPONENT))
        Files.delete(repository.root.resolve(SYSTEM))

        assertThat(kinds(SYSTEM, renamed, other)).containsExactly(other to "new-back-door")
    }

    private companion object {
        const val SYSTEM = "src/test/kotlin/OrderSystemTest.kt"
        const val COMPONENT = "@Autowired lateinit var orders: OrderService"
    }
}
