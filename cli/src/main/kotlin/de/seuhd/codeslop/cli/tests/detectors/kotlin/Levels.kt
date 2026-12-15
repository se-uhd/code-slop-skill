package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.lastBefore
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.ScanContext

internal enum class Level { UNIT, SYSTEM, INTEGRATION, OTHER, NONE }

internal class Levels private constructor(
    val index: KotlinIndex,
    val origins: Origins
) {
    private val known = mutableMapOf<KotlinClass, Level>()

    fun level(type: KotlinClass): Level = known.getOrPut(type) { read(type) }

    private fun read(type: KotlinClass): Level {
        val hierarchy = hierarchy(type)
        val names =
            hierarchy.map { it.name } +
                type.file.path
                    .substringAfterLast('/')
                    .removeSuffix(".kt")
        val tags = hierarchy.flatMap(::tags).mapNotNull(::folder)
        val documented =
            hierarchy
                .mapNotNull { type -> type.kdoc?.let { SENTENCE.find(it)?.value } }
                .flatMap { DOCUMENTED.findAll(it) }
                .mapNotNull { folder(it.groupValues[1]) }
        val levels =
            buildList {
                names.mapNotNullTo(this) { named(unowned(it)) }
                addAll(tags)
                addAll(documented)
                addAll(folders(type.file.path))
            }
        return PRIORITY.firstOrNull { it in levels } ?: Level.NONE
    }

    fun system(file: SourceFile): Boolean =
        tests(file).any { type ->
            level(type).let { it == Level.SYSTEM || (it == Level.NONE && served(type)) }
        } ||
            glue(file)

    private fun unowned(name: String): String {
        val owner = (name.length - 1 downTo 1).firstOrNull { name.substring(0, it) in index.productionNames }
        return owner?.let { name.substring(it) } ?: name
    }

    fun unit(type: KotlinClass): Boolean =
        when (level(type)) {
            Level.UNIT -> true
            Level.NONE -> !served(type)
            else -> false
        }

    fun tests(file: SourceFile): List<KotlinClass> {
        val tokens = file.tokens
        return index.classes(file).filter { tokens.enclosing(it.keyword) == null }
    }

    fun hierarchy(type: KotlinClass): List<KotlinClass> = listOf(type) + origins.scopes.supers(type)

    private fun served(type: KotlinClass): Boolean {
        val hierarchy = hierarchy(type)
        return hierarchy.any(::listening) && hierarchy.any { index.sendsRequests(it.file.path) }
    }

    private fun listening(type: KotlinClass): Boolean =
        "SpringBootTest" in type.annotations && Infrastructure.onPort(type)

    private fun glue(file: SourceFile): Boolean {
        if (Kotlin.annotations(file).none { it.of(STEPS, CUCUMBER) }) return false
        val contexts =
            index.around(file.path).mapNotNull { index.file(it) }.filter { sibling ->
                index.classes(sibling).any { "CucumberContextConfiguration" in it.annotations && listening(it) }
            }
        return contexts.isNotEmpty() &&
            (index.sendsRequests(file.path) || contexts.any { index.sendsRequests(it.path) })
    }

    private fun folders(path: String): List<Level> {
        val directories = path.split('/').dropLast(1)
        return directories.indices.mapNotNull { at ->
            folder(directories[at])?.takeIf { !index.mirrorsProduction(directories.take(at + 1).joinToString("/")) }
        }
    }

    companion object {
        private val PRIORITY = listOf(Level.UNIT, Level.SYSTEM, Level.INTEGRATION, Level.OTHER)
        private val STEPS = setOf("Given", "When", "Then", "And", "But")
        private const val CUCUMBER = "io.cucumber."
        private val UNIT_WORD = Regex("Unit(?![a-z])")
        private val SENTENCE = Regex("""^[^.]*""")
        private val DOCUMENTED =
            Regex(
                "(?i)\\b(unit|integration|system|acceptance|end-to-end|e2e|component|contract|functional|smoke)" +
                    "[- ]tests?\\b"
            )
        private val NAMES =
            listOf(
                Regex("SystemTests?$") to Level.SYSTEM,
                Regex("(?:IntegrationTests?|IT|ITCase)$") to Level.INTEGRATION,
                Regex("(?:Acceptance|E2E|EndToEnd|Component|Contract|Functional|Smoke)Tests?$") to Level.OTHER
            )
        private val FOLDERS =
            mapOf(
                "unit" to Level.UNIT,
                "system" to Level.SYSTEM,
                "integration" to Level.INTEGRATION,
                "integ" to Level.INTEGRATION,
                "int" to Level.INTEGRATION,
                "it" to Level.INTEGRATION
            ) +
                listOf("acceptance", "e2e", "endtoend", "component", "contract", "functional", "smoke").associateWith {
                    Level.OTHER
                }

        private fun tags(type: KotlinClass): List<String> {
            val tokens = type.file.tokens
            return type.head
                .filter { tokens.isWord(it, "Tag") && tokens.isSymbol(it - 1, "@") && tokens.isSymbol(it + 1, "(") }
                .mapNotNull { at -> tokens.getOrNull(at + 2)?.takeIf { it.kind == Token.Kind.STRING }?.text }
        }

        /** The test levels for the scan of [context], built once per scan. */
        fun of(context: ScanContext): Levels =
            context.shared("kotlin-levels") {
                val index = KotlinIndex.of(context)
                Levels(index, Origins(index))
            }

        /** The level in a class or file name, such as [Level.SYSTEM] for `OrderSystemTest`. */
        fun named(name: String): Level? {
            val stem = name.removeSuffix(".kt")
            return if (UNIT_WORD.containsMatchIn(stem)) {
                Level.UNIT
            } else {
                NAMES.firstOrNull { it.first.containsMatchIn(stem) }?.second
            }
        }

        /** The level in a folder name, such as [Level.INTEGRATION] for `integrationTest`. */
        fun folder(name: String): Level? {
            val bare = name.lowercase().replace("-", "").replace("_", "")
            return FOLDERS[bare.removePrefix("test").removeSuffix("tests").removeSuffix("test")]
        }
    }
}

internal object Tests {
    private val TESTS = setOf("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate")
    private val SETUP =
        setOf("BeforeEach", "AfterEach", "BeforeAll", "AfterAll", "Before", "After", "BeforeTest", "AfterTest", "Given")
    private val EXPECTED_FIRST =
        setOf(
            "assertEquals",
            "assertNotEquals",
            "assertSame",
            "assertNotSame",
            "assertArrayEquals",
            "assertIterableEquals",
            "assertLinesMatch",
            "assertInstanceOf",
            "assertContentEquals"
        )
    private val VALUE_FIRST =
        setOf("assertTrue", "assertFalse", "assertNull", "assertNotNull", "assertIs", "assertIsNot", "assertContains")
    private val BLOCKS =
        setOf("assertThrows", "assertDoesNotThrow", "assertFailsWith", "assertFails", "assertTimeout", "assertAll")
    private val BLOCK_ASSERTIONS = setOf("assertThatThrownBy", "assertThatCode", "assertThatNoException")
    private val ACTUAL = setOf("actual", "condition", "value", "iterable", "array")
    private val WAITS = setOf("untilAsserted", "until")
    private val AWAIT = setOf("await", "Awaitility")
    private const val MAX_CALLERS = 4

    fun annotations(
        file: SourceFile,
        function: DeclaredFunction
    ): Set<String> = keyword(file, function)?.let { KotlinIndex.annotationsBefore(file, it) }.orEmpty()

    fun test(
        file: SourceFile,
        function: DeclaredFunction
    ): Boolean = annotations(file, function).any { it in TESTS }

    /**
     * Whether [function] prepares or ends a test: a setup or teardown function such as `@BeforeEach`, or a private
     * helper that only such functions of [functions] call, also through a local function. A call belongs to the first
     * function of [functions] that contains it, which in source order is the outermost one.
     */
    fun setup(
        file: SourceFile,
        function: DeclaredFunction,
        functions: List<DeclaredFunction>,
        depth: Int = 0
    ): Boolean {
        val tokens = file.tokens
        val keyword = keyword(file, function)
        val private =
            keyword != null &&
                Kotlin.modified(tokens, KotlinIndex.declarationStart(tokens, keyword), keyword, "private")
        val callers =
            file.calls
                .filter {
                    it.simpleName == function.name &&
                        it.chain.links
                            .take(it.position)
                            .all { link -> link.name == "this" }
                }.map { call -> functions.firstOrNull { tokens[call.link.index].start in it.body } }
        val helper =
            private && depth < MAX_CALLERS && callers.isNotEmpty() &&
                callers.all { it != null && it != function && setup(file, it, functions, depth + 1) }
        return annotations(file, function).any { it in SETUP } || helper
    }

    fun keyword(
        file: SourceFile,
        function: DeclaredFunction
    ): Int? {
        val tokens = file.tokens
        return tokens.lastBefore(tokens.indexAt(function.offset)) { tokens.isWord(it, "fun") }
    }

    /** Whether [call] checks that a block throws or completes, such as `assertThrows { ... }`. */
    fun block(call: Call): Boolean =
        call.simpleName in BLOCKS || call.simpleName in BLOCK_ASSERTIONS || call.rest.any { it.name == "isThrownBy" }

    /**
     * The assertions in [file], each with the token ranges of the values that it checks. An assertion inside an
     * Awaitility wait such as `untilAsserted { ... }` waits for a state and does not check a result, so it is left out.
     */
    fun checks(file: SourceFile): List<Pair<Call, List<IntRange>>> {
        val tokens = file.tokens
        val waits =
            file.calls
                .filter { call -> call.simpleName in WAITS && call.chain.links.any { it.name in AWAIT } }
                .flatMap { call -> call.link.calls + listOfNotNull(call.link.lambda) }
                .toSet()
        return file.calls
            .filter { call -> tokens.enclosings(call.link.index).none { it in waits } }
            .mapNotNull { call -> checked(tokens, call).takeIf { it.isNotEmpty() }?.let { call to it } }
    }

    private fun checked(
        tokens: Tokens,
        call: Call
    ): List<IntRange> {
        val name = call.simpleName
        val arguments = call.arguments.map { Kotlin.value(tokens, it) }
        val labeled = call.arguments.filter { label(tokens, it) != null }
        val positional = call.arguments.filter { label(tokens, it) == null }
        val actual = labeled.firstOrNull { label(tokens, it) in ACTUAL }?.let { Kotlin.value(tokens, it) }
        val lambda = listOfNotNull(call.link.lambda?.let { tokens.inside(it) })
        val thrown =
            call.rest.filter { it.name == "isThrownBy" }.flatMap { link ->
                call.chain.arguments(link) + listOfNotNull(link.lambda?.let { tokens.inside(it) })
            }
        return when {
            name.startsWith("assertThat") -> {
                buildList {
                    addAll(arguments)
                    addAll(lambda)
                    addAll(thrown)
                }
            }

            name in EXPECTED_FIRST -> {
                listOfNotNull(actual ?: positional.getOrNull(1))
            }

            name in VALUE_FIRST -> {
                listOfNotNull(actual ?: positional.firstOrNull())
            }

            name in BLOCKS -> {
                arguments + lambda
            }

            else -> {
                emptyList()
            }
        }
    }

    private fun label(
        tokens: Tokens,
        argument: IntRange
    ): String? = tokens.word(argument.first)?.takeIf { tokens.isSymbol(argument.first + 1, "=") }
}

internal object GrayBox {
    private val LABEL = Regex("(?i)\\bgr[ae]y[- ]?box\\b")
    private val WORD = Regex("[A-Za-z]{2,}")
    private const val MIN_REASON = 2
    private val FILLER =
        setOf(
            "the",
            "this",
            "these",
            "that",
            "those",
            "test",
            "tests",
            "is",
            "are",
            "be",
            "one",
            "two",
            "all",
            "each",
            "of",
            "its",
            "class",
            "and",
            "only",
            "also",
            "an"
        )

    /**
     * Whether the KDoc of [function], or of an enclosing class in [classes], marks a gray-box test with the word
     * `gray-box` and a reason of at least two other words.
     */
    fun declared(
        file: SourceFile,
        function: DeclaredFunction,
        classes: List<KotlinClass>
    ): Boolean {
        val tokens = file.tokens
        val own =
            Tests
                .keyword(
                    file,
                    function
                )?.let { KotlinClass.kdoc(file, KotlinIndex.declarationStart(tokens, it)) }
        val at = tokens.indexAt(function.offset)
        val enclosing = classes.filter { at in it }.mapNotNull { it.kdoc }
        return (listOfNotNull(own) + enclosing).any(::declares)
    }

    private fun declares(kdoc: String): Boolean {
        val words = WORD.findAll(LABEL.replace(kdoc, " ")).map { it.value.lowercase() }.filter { it !in FILLER }
        return LABEL.containsMatchIn(kdoc) && words.count() >= MIN_REASON
    }
}

internal object Mocks {
    private val MOCKS = setOf("MockitoBean", "MockBean", "MockkBean", "Mock", "MockK")
    private val MOCK_CALLS = setOf("mock", "mockk", "mockkClass")
    private const val MOCKITO = "Mockito"

    /** The mocks that [type] declares, each with the mocked type as written in the code and the line of the mock. */
    fun of(type: KotlinClass): List<Pair<String, Int>> {
        val file = type.file
        val tokens = file.tokens
        val members =
            (type.properties + type.parameters)
                .filter { member -> member.annotations.any { it in MOCKS } && member.type != null }
                .map { it.type!! to tokens.line(it.index) }
        val calls =
            file.calls
                .filter { it.simpleName in MOCK_CALLS && it.link.index in type }
                .filter {
                    it.position == 0 || (
                        it.position == 1 && it.chain.links
                            .first()
                            .name == MOCKITO
                    )
                }.mapNotNull { call -> mocked(tokens, call)?.let { it to call.line } }
        return (members + calls).sortedBy { it.second }
    }

    private fun mocked(
        tokens: Tokens,
        call: Call
    ): String? {
        val typed =
            call.link.typeArguments
                ?.first
                ?.let { tokens.qualified(it) }
                ?.takeIf { it.isNotEmpty() }
        val literal = call.arguments.firstOrNull()?.let { Expressions.classLiteral(tokens, it) }
        val words = typed ?: literal?.filter { tokens.word(it) != null }
        return words?.joinToString(".") { tokens[it].text }?.ifEmpty { null }
    }
}

internal data class Started(
    val what: String,
    val index: Int
)

internal object Infrastructure {
    private const val SPRING = "Spring"
    private const val SERVED = "Spring with a server on a port"
    private val PORTS = arrayOf("RANDOM_PORT", "DEFINED_PORT")
    private const val CONTAINERS = "Testcontainers"
    private const val DATABASE = "a database"
    private val ANNOTATIONS =
        setOf(
            "SpringBootTest",
            "DataJpaTest",
            "DataJdbcTest",
            "JdbcTest",
            "JooqTest",
            "DataMongoTest",
            "DataR2dbcTest",
            "DataRedisTest",
            "DataNeo4jTest",
            "DataCassandraTest",
            "DataElasticsearchTest",
            "DataLdapTest",
            "DataCouchbaseTest",
            "JsonTest",
            "RestClientTest",
            "SpringJUnitConfig",
            "SpringJUnitWebConfig",
            "ContextConfiguration"
        )
    private val CALLS =
        mapOf(
            "SpringApplication.run" to SPRING,
            "runApplication" to SPRING,
            "SpringApplicationBuilder" to SPRING,
            "AnnotationConfigApplicationContext" to SPRING,
            "DriverManager.getConnection" to DATABASE,
            "EmbeddedDatabaseBuilder" to DATABASE
        )

    /**
     * What [type] starts and the index of the token that starts it. That token is an annotation such as
     * `@SpringBootTest`, also a repository annotation that carries one, or a call such as a container constructor.
     */
    fun of(
        type: KotlinClass,
        index: KotlinIndex
    ): Started? {
        val file = type.file
        val tokens = file.tokens
        val range = type.head.first..maxOf(type.keyword, type.body.last)
        val annotations = Kotlin.annotations(file).filter { it.at in range }
        val spring = annotations.firstOrNull { spring(tokens, it) || composed(type, it, index) }
        val containers = annotations.firstOrNull { it.of(setOf("Testcontainers", "Container"), "org.testcontainers.") }
        val called =
            file.calls
                .filter { it.link.index in range }
                .firstNotNullOfOrNull { call -> what(call)?.let { Started(it, call.link.index) } }
        return listOfNotNull(
            spring?.let { Started(if (onPort(type)) SERVED else SPRING, it.at) },
            containers?.let { Started(CONTAINERS, it.at) },
            called
        ).minByOrNull { it.index }
    }

    /** Whether the annotations of [type] start the application server on a port, such as with `RANDOM_PORT`. */
    fun onPort(type: KotlinClass): Boolean =
        type.file.tokens.let { tokens -> type.head.any { tokens.isWord(it, *PORTS) } }

    private fun spring(
        tokens: Tokens,
        annotation: Annotation
    ): Boolean {
        val extension = annotation.arguments?.let { tokens.inside(it) }?.any { tokens.isWord(it, "SpringExtension") }
        return annotation.simpleName in ANNOTATIONS || (annotation.simpleName == "ExtendWith" && extension == true)
    }

    private fun composed(
        type: KotlinClass,
        annotation: Annotation,
        index: KotlinIndex
    ): Boolean {
        val declared = index.declaring(type.file, annotation.simpleName)?.let { index.file(it) }
        val carrier = declared?.let { file -> index.classes(file).firstOrNull { it.name == annotation.simpleName } }
        return carrier != null && carrier != type && carrier.annotations.any { it in ANNOTATIONS }
    }

    private fun what(call: Call): String? {
        val key =
            call.name
                .split('.')
                .takeLast(2)
                .joinToString(".")
        val constructor = call.simpleName.first().isUpperCase() && call.name.startsWith("org.testcontainers.")
        return CALLS[key] ?: CALLS[call.simpleName]?.takeIf { call.position == 0 } ?: CONTAINERS.takeIf { constructor }
    }
}
