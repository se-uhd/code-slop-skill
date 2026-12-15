package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.continues
import de.seuhd.codeslop.cli.lang.statementBefore
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext

private const val PROFILE = "kotlin/jvm"

/** A detector of a system test rule that reads only files with a system test. */
abstract class SystemTestDetector : Detector {
    final override val profile = PROFILE

    final override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val levels = Levels.of(context)
        return if (levels.system(file)) findings(file, levels) else emptyList()
    }

    internal abstract fun findings(
        file: SourceFile,
        levels: Levels
    ): List<Finding>
}

/**
 * `system-test-checks-back-door`: a system test assertion that checks a value from an application component or the
 * database and not from a request. The value may pass through a local value or a helper of the class or its
 * superclasses. A component is a property that Spring injects, also as a spy, with a type that the production code
 * declares. The database is a JDBC type or `DriverManager`. Setup functions such as `@BeforeEach` pass, and so does a
 * test with `gray-box` and a reason of at least two words in its KDoc or the KDoc of its class.
 */
class JvmSystemCheckThroughBackDoor : SystemTestDetector() {
    override val rule = "system-test-checks-back-door"

    override fun findings(
        file: SourceFile,
        levels: Levels
    ): List<Finding> {
        val origins = levels.origins
        val classes = levels.index.classes(file)
        val functions = levels.index.functions(file)
        return Tests
            .checks(file)
            .filter { (call, ranges) ->
                val function = origins.scopes.function(file, call.link.index)
                function != null && !Tests.setup(file, function, functions) &&
                    !GrayBox.declared(file, function, classes) && back(ranges.flatMap { origins.value(file, it) })
            }.map { Finding(it.first.line, MESSAGE) }
            .distinct()
    }

    private fun back(found: List<Origin>): Boolean = found.isNotEmpty() && Origin.REQUEST !in found

    private companion object {
        const val MESSAGE =
            "The system test checks a value that it reads from a component or the database, not through the " +
                "interface. Read the result with a request, or give the reason for a gray-box test in its KDoc."
    }
}

/**
 * `system-test-calls-back-door`: a system test that does not send a request and whose action calls an application
 * component, also through a helper. The action is the last statement before the last assertion, or the last statement
 * of a test without assertions. A Cucumber `@When` step counts as a test too, next to a Cucumber context configuration
 * that starts the application on a port.
 */
class JvmSystemActionThroughBackDoor : SystemTestDetector() {
    override val rule = "system-test-calls-back-door"

    override fun findings(
        file: SourceFile,
        levels: Levels
    ): List<Finding> {
        val classes = levels.index.classes(file)
        val checks = Tests.checks(file)
        return levels.index
            .functions(file)
            .filter { function -> Tests.test(file, function) || "When" in Tests.annotations(file, function) }
            .mapNotNull { function ->
                val body = levels.origins.scopes.body(file, function)
                action(file, levels.origins, body, checks)?.takeIf { !GrayBox.declared(file, function, classes) }
            }.map { Finding(file.tokens.line(it), MESSAGE) }
            .distinct()
    }

    private fun action(
        file: SourceFile,
        origins: Origins,
        body: IntRange,
        checks: List<Pair<Call, List<IntRange>>>
    ): Int? {
        val tokens = file.tokens
        val own = checks.filter { it.first.link.index in body }
        val extents = own.map { it.first.chain.start..it.first.chain.end }
        val statements =
            origins
                .starts(file, body)
                .filter { opens(tokens, it) }
                .mapNotNull { start -> Chain.at(tokens, start)?.let { start to listOf(start..it.end) } }
                .filter { (start, ranges) -> extents.none { it.first <= ranges.first().last && start <= it.last } }
        val blocks = own.filter { Tests.block(it.first) }.map { it.first.chain.start to it.second }
        val last = own.maxOfOrNull { it.first.chain.start } ?: body.last
        val action =
            (statements.filter { it.first < last } + blocks.filter { it.first <= last }).maxByOrNull { it.first }
        val effect = action?.second.orEmpty().flatMap { origins.effect(file, it) }
        return action?.first?.takeIf { Origin.COMPONENT in effect && Origin.REQUEST !in origins.effect(file, body) }
    }

    private fun opens(
        tokens: Tokens,
        start: Int
    ): Boolean {
        val before = start - 1
        val declared = tokens.isSymbol(before, "=") && tokens.word(tokens.statementBefore(before).last()) in DECLARING
        return declared || !tokens.continues(before, start) || OPENING.any { tokens.isSymbol(before, it) }
    }

    private companion object {
        private val DECLARING = setOf("val", "var")
        private val OPENING = listOf("{", ";", "->")
        const val MESSAGE =
            "The system test runs its action through a component of the application and not through a request. " +
                "Send the request, or give the reason for a gray-box test in its KDoc."
    }
}

/**
 * `unit-test-starts-infrastructure`: a unit test that starts Spring, also with a server on a port, Testcontainers, or a
 * database, directly or through its superclass. A test is a unit test if its name has `Unit` or it is in a folder
 * `unit`, or if no class name and no folder gives a level such as `system`. A folder that mirrors a production package
 * does not give a level. A stub server that the test serves is a double, and `controller-test-mocks-services` covers a
 * web layer slice such as `@WebMvcTest`.
 */
class JvmUnitTestStartsInfrastructure : Detector {
    override val rule = "unit-test-starts-infrastructure"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val levels = Levels.of(context)
        return levels
            .tests(file)
            .filter { type -> tested(file, type, levels) && levels.unit(type) }
            .mapNotNull { type ->
                val own = Infrastructure.of(type, levels.index)
                val started =
                    own ?: levels.origins.scopes
                        .supers(type)
                        .firstNotNullOfOrNull { Infrastructure.of(it, levels.index) }
                started?.let {
                    val line = file.tokens.line(own?.index ?: type.keyword)
                    Finding(line, "The unit test starts ${it.what}. $FIX")
                }
            }
    }

    private fun tested(
        file: SourceFile,
        type: KotlinClass,
        levels: Levels
    ): Boolean = levels.index.functions(file).any { file.tokens.indexAt(it.offset) in type && Tests.test(file, it) }

    private companion object {
        const val FIX =
            "Replace the dependency with a double, or name the level of the test, such as an integration test."
    }
}

/**
 * `integration-test-mocks-subject`: an integration test that mocks the class in its own name, or the implementation of
 * that class with the suffix `Impl`, such as `OrderService` in `OrderServiceIntegrationTest`. A mock is a property
 * with `@MockitoBean`, `@MockBean`, `@MockkBean`, `@Mock`, or `@MockK`, or a call of `mock` or `mockk`.
 */
class JvmIntegrationTestMocksSubject : Detector {
    override val rule = "integration-test-mocks-subject"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val levels = Levels.of(context)
        return levels
            .tests(file)
            .filter { levels.level(it) == Level.INTEGRATION }
            .flatMap { type ->
                val subject = SUFFIX.replace(type.name, "")
                Mocks
                    .of(type)
                    .map { (mocked, line) -> mocked.substringAfterLast('.') to line }
                    .filter { (mocked, _) -> subject.isNotEmpty() && (mocked == subject || mocked == subject + "Impl") }
                    .map { (mocked, line) ->
                        Finding(
                            line,
                            "The integration test mocks $mocked, the class that it integrates according to " +
                                "its name. $FIX"
                        )
                    }
            }
    }

    private companion object {
        private val SUFFIX = Regex("(?:Integration)?(?:Tests?|IT|ITCase)$")
        const val FIX = "Run the real component."
    }
}

/**
 * `controller-test-mocks-services`: a unit test that runs a controller through MockMvc with a mock of a service. The
 * rule sets a convention, so the scanner reports it only in a repository that lists it in `[tests] conventions`.
 */
class JvmControllerTestMocksServices : Detector {
    override val rule = "controller-test-mocks-services"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val levels = Levels.of(context)
        val tokens = file.tokens
        return levels
            .tests(file)
            .filter { type ->
                levels.unit(type) &&
                    sequenceOf(type.head, type.body).flatten().any {
                        tokens.word(it)?.let { word -> resolved(file, word) } in MOCK_MVC
                    }
            }.mapNotNull { type ->
                Mocks.of(type).firstOrNull { (mocked, _) ->
                    levels.index.declaring(file, mocked)?.let { levels.index.production(it) } == true
                }
            }.map { (mocked, line) ->
                Finding(
                    line,
                    "The unit test runs a controller through a mock of the web layer with a mock of $mocked. " +
                        "Test the controller through a request to the running application, as [tests] conventions asks."
                )
            }
    }

    private fun resolved(
        file: SourceFile,
        word: String
    ): String = file.imports.resolve(word).substringAfterLast('.')

    private companion object {
        private val MOCK_MVC =
            setOf(
                "MockMvc",
                "MockMvcTester",
                "MockMvcBuilders",
                "WebMvcTest",
                "AutoConfigureMockMvc",
                "WebTestClient",
                "WebFluxTest",
                "AutoConfigureWebTestClient"
            )
    }
}
