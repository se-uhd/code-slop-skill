package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The classes, functions, and KDoc of a Kotlin file, and the index of the Kotlin files in a repository, which the test
 * level rules read.
 */
class KotlinStructureTest {
    @TempDir
    lateinit var root: Path

    private fun source(
        text: String,
        path: String = "src/test/kotlin/ShopTest.kt"
    ): SourceFile = SourceFile(path, Languages.of(path) { text }!!, text)

    private fun index(files: Map<String, String>): KotlinIndex {
        files.forEach { [path, text] ->
            Files.createDirectories(root.resolve(path).parent)
            Files.writeString(root.resolve(path), text)
        }
        val context = ScanContext(root, Config.EMPTY, TestFiles(root, Config.EMPTY), emptyList(), files.keys.toList())
        return KotlinIndex.of(context)
    }

    @Test
    fun `reads the header of a class with its parameters and its superclass`() {
        val file =
            source(
                """
                @SpringBootTest
                class ShopTest<T> @Autowired constructor(
                    @Autowired private val orders: OrderService,
                    val count: Int = 1,
                    plain: String
                ) : Base<T>(count), Iface {
                    val x = 1
                }
                abstract class Other : Iface, shop.Base()
                class Bare
                class Marked : Iface
                class Injected @Inject() constructor(val id: Int) : Base()
                """.trimIndent()
            )

        val classes = KotlinClass.of(file)

        assertThat(classes.map { it.name }).containsExactly("ShopTest", "Other", "Bare", "Marked", "Injected")
        assertThat(classes.map { it.superclass }).containsExactly("Base", "shop.Base", null, null, "Base")
        assertThat(classes[4].parameters.map { it.name }).containsExactly("id")
        assertThat(classes[0].parameters.map { Triple(it.name, it.type, it.annotations) }).containsExactly(
            Triple("orders", "OrderService", setOf("Autowired")),
            Triple("count", "Int", emptySet()),
            Triple("plain", "String", emptySet())
        )
        assertThat(classes[0].annotations).containsExactly("SpringBootTest")
        assertThat(file.tokens.render(classes[0].body)).isEqualTo("val x = 1")
        assertThat(classes[2].body).isEmpty()
        assertThat(KotlinClass.of(source("val type = String::class"))).isEmpty()
    }

    @Test
    fun `reads the properties of the body, not those of a function or a nested class`() {
        val file =
            source(
                """
                class ShopTest {
                    @Suppress("x") @field:Autowired
                    private lateinit var orders: org.shop.OrderService

                    private val names = listOf("tea")
                    val total by lazy { 1 }
                    var open: Boolean
                    val handler: (Int) -> Unit = {}

                    fun local() {
                        val inner = 1
                    }

                    class Nested {
                        val deep = 1
                    }
                }
                """.trimIndent()
            )

        val properties = KotlinClass.of(file).first().properties

        assertThat(properties.map { it.name }).containsExactly("orders", "names", "total", "open", "handler")
        assertThat(properties.map { it.type }).containsExactly("org.shop.OrderService", null, null, "Boolean", null)
        assertThat(properties.first().annotations).containsExactlyInAnyOrder("Suppress", "Autowired")
        assertThat(properties.map { it.initializer != null }).containsExactly(false, true, true, false, true)
        assertThat(file.tokens.render(properties[1].initializer!!)).isEqualTo("listOf ( \"tea\" )")
        assertThat(
            KotlinClass
                .of(file)
                .first()
                .functions
                .map { it.name }
        ).containsExactly("local")
    }

    @Test
    fun `reads the functions with a body, also with a name in backticks, a receiver, or type parameters`() {
        val file =
            source(
                """
                class ShopTest {
                    @Test
                    fun `adds a line`() {
                        check(1)
                    }

                    fun <T> T.same(): T = this

                    abstract fun open(): Int

                    fun total(): List<Int> =
                        listOf(1)

                    fun block(): Int {
                        return 1
                    }
                }
                """.trimIndent()
            )

        val functions = KotlinClass.functions(file)

        assertThat(functions.map { it.name }).containsExactly("adds a line", "same", "total", "block")
        assertThat(
            functions.map {
                file.text
                    .substring(it.body)
                    .lines()
                    .first()
                    .trim()
            }
        ).containsExactly("{", "this", "listOf(1)", "{")
        assertThat(KotlinClass.functions(source("fun broken("))).isEmpty()
        assertThat(KotlinClass.functions(source("fun last() ="))).isEmpty()
    }

    @Test
    fun `reads the KDoc right above a declaration with its annotations, and no other comment`() {
        val file =
            source(
                """
                /** The tests. */

                class ShopTest {
                    /** A test. */
                    @Test
                    @Tag("x")
                    fun first() {}

                    /* A block. */
                    fun second() {}

                    /** A test. */
                    val x = 1
                    fun third() {}
                }
                """.trimIndent()
            )
        val tokens = file.tokens
        val starts =
            tokens.indices.filter { tokens.isWord(it, "fun", "class") }.map { KotlinIndex.declarationStart(tokens, it) }

        assertThat(
            starts.map { KotlinClass.kdoc(file, it) }
        ).containsExactly("/** The tests. */", "/** A test. */", null, null)
        assertThat(KotlinClass.kdoc(file, tokens.size)).isNull()
        assertThat(KotlinClass.kdoc(source("class A"), 0)).isNull()
    }

    @Test
    fun `finds the file of a type, of a top-level function, and of a member of a type`() {
        val index =
            index(
                mapOf(
                    "src/main/kotlin/shop/Order.kt" to
                        "package shop\n\ndata class Order(val id: Int)\n\nfun total() = 1\n",
                    "src/test/kotlin/shop/Utils.kt" to "package shop\n\nobject Utils {\n    fun client() = 1\n}\n",
                    "src/test/kotlin/Free.kt" to "class Free\n",
                    "src/main/java/shop/Legacy.java" to "package shop;\n\npublic interface Legacy {\n}\n",
                    "src/test/java/shop/LegacyTest.java" to "package shop;\n\nclass LegacyTest {\n}\n",
                    "vendor/shop/src/main/kotlin/Own.kt" to "class Own\n",
                    "build/generated/Gen.kt" to "class Gen\n"
                )
            )

        assertThat(index.declaring("shop.Order")).isEqualTo("src/main/kotlin/shop/Order.kt")
        assertThat(index.declaring("shop.total")).isEqualTo("src/main/kotlin/shop/Order.kt")
        assertThat(index.declaring("shop.Utils.client")).isEqualTo("src/test/kotlin/shop/Utils.kt")
        assertThat(index.declaring("Free")).isEqualTo("src/test/kotlin/Free.kt")
        assertThat(index.declaring("other.Order")).isNull()
        assertThat(index.production("src/main/kotlin/shop/Order.kt")).isTrue()
        assertThat(index.production("src/test/kotlin/shop/Utils.kt")).isFalse()
        assertThat(index.declaring("shop.Legacy")).isEqualTo("src/main/java/shop/Legacy.java")
        assertThat(index.production("src/main/java/shop/Legacy.java")).isTrue()
        assertThat(index.production("src/test/java/shop/LegacyTest.java")).isFalse()
        assertThat(index.declaring("Own")).isEqualTo("vendor/shop/src/main/kotlin/Own.kt")
        assertThat(index.declaring("Gen")).isNull()
        assertThat(index.productionNames).contains("Order", "total", "Legacy").doesNotContain("Utils", "Free")
        assertThat(index.around("src/test/kotlin/shop/deep/Steps.kt"))
            .containsExactlyInAnyOrder("src/test/kotlin/shop/Utils.kt", "src/test/kotlin/Free.kt")
        assertThat(index.around("src/test/kotlin/Other.kt")).containsExactly("src/test/kotlin/Free.kt")
    }

    @Test
    fun `qualifies a name by its import, by its package, or as written`() {
        val index = index(emptyMap())
        val imported = source("package shop\n\nimport other.Order\n\nclass A")

        assertThat(index.qualify(imported, "Order.Line")).isEqualTo("other.Order.Line")
        assertThat(index.qualify(imported, "Item")).isEqualTo("shop.Item")
        assertThat(index.qualify(imported, "java.sql.Connection")).isEqualTo("java.sql.Connection")
        assertThat(index.qualify(source("class A", "src/test/kotlin/Free.kt"), "Item")).isEqualTo("Item")
        assertThat(KotlinIndex.packageOf(imported)).isEqualTo("shop")
        assertThat(KotlinIndex.packageOf(source("class A"))).isNull()
    }

    @Test
    fun `reads a folder as a package where the production code of its module has the same folder`() {
        val index =
            index(
                mapOf(
                    "data/src/main/kotlin/shop/system/Clock.kt" to "class Clock",
                    "src/main/kotlin/integration/Order.kt" to "class Order"
                )
            )

        assertThat(index.mirrorsProduction("data/src/test/kotlin/shop/system")).isTrue()
        assertThat(index.mirrorsProduction("data/src/test/kotlin/shop")).isTrue()
        assertThat(index.mirrorsProduction("src/test/kotlin/integration")).isTrue()
        assertThat(index.mirrorsProduction("src/test/kotlin/shop/system")).isFalse()
        assertThat(index.mirrorsProduction("app/src/test/kotlin/shop/system")).isFalse()
        assertThat(index.mirrorsProduction("data/lib/shop/system")).isFalse()
    }

    @Test
    fun `sends requests through an import of a client, also through a file that imports one`() {
        val index =
            index(
                mapOf(
                    "src/test/kotlin/shop/Requests.kt" to
                        "package shop\n\nimport org.springframework.web.client.RestClient\n\nobject Requests\n",
                    "src/test/kotlin/shop/OrderTest.kt" to "package shop\n\nimport shop.Requests\n\nclass OrderTest\n",
                    "src/test/kotlin/shop/Loop.kt" to "package shop\n\nimport shop.Loop\n\nobject Loop\n",
                    "src/main/kotlin/shop/Client.kt" to
                        "package shop\n\nimport org.springframework.web.client.RestClient\n\nclass Client\n"
                )
            )

        assertThat(index.sendsRequests("src/test/kotlin/shop/Requests.kt")).isTrue()
        assertThat(index.sendsRequests("src/test/kotlin/shop/OrderTest.kt")).isTrue()
        assertThat(index.sendsRequests("src/test/kotlin/shop/Loop.kt")).isFalse()
        assertThat(index.sendsRequests("src/main/kotlin/shop/Client.kt")).isTrue()
        assertThat(index.sendsRequests("src/test/kotlin/Missing.kt")).isFalse()
    }

    @Test
    fun `reads the level that a name or a folder names`() {
        assertThat(listOf("OrderUnitTest", "UnitTest.kt", "CommunityTest").map { Levels.named(it) })
            .containsExactly(Level.UNIT, Level.UNIT, null)
        assertThat(
            listOf("OrderSystemTests", "OrderIT", "OrderITCase", "OrderIntegrationTests").map { Levels.named(it) }
        ).containsExactly(Level.SYSTEM, Level.INTEGRATION, Level.INTEGRATION, Level.INTEGRATION)
        assertThat(listOf("OrderE2ETest", "OrderSmokeTests", "OrderTest", "SystemClock").map { Levels.named(it) })
            .containsExactly(Level.OTHER, Level.OTHER, null, null)
        assertThat(
            listOf("integrationTest", "test-integration", "intTest", "system_tests", "IT", "unit", "test", "shop").map {
                Levels.folder(it)
            }
        ).containsExactly(
            Level.INTEGRATION,
            Level.INTEGRATION,
            Level.INTEGRATION,
            Level.SYSTEM,
            Level.INTEGRATION,
            Level.UNIT,
            null,
            null
        )
    }
}
