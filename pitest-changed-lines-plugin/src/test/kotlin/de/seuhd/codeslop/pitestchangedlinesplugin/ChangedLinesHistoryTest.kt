package de.seuhd.codeslop.pitestchangedlinesplugin

import de.seuhd.codeslop.pitestchangedlinesplugin.ClassGraphTest.Companion.classFile
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.pitest.classinfo.ClassName
import org.pitest.coverage.CoverageDatabase
import org.pitest.coverage.TestInfo
import org.pitest.mutationtest.DetectionStatus
import org.pitest.mutationtest.History
import org.pitest.mutationtest.HistoryFactory
import org.pitest.mutationtest.HistoryParams
import org.pitest.mutationtest.MutationResult
import org.pitest.mutationtest.MutationStatusTestPair
import org.pitest.mutationtest.config.ReportOptions
import org.pitest.mutationtest.engine.Location
import org.pitest.mutationtest.engine.MutationDetails
import org.pitest.mutationtest.engine.MutationIdentifier
import org.pitest.mutationtest.incremental.WriterFactory
import org.pitest.plugin.FeatureSelector
import org.pitest.plugin.FeatureSetting
import org.pitest.plugin.ToggleStatus
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InvalidClassException
import java.io.ObjectOutputStream
import java.io.PrintWriter
import java.io.StringReader
import java.io.StringWriter
import java.lang.reflect.Proxy
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.Optional
import java.util.ServiceLoader
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * The history as PIT runs it: found as a service, created for the feature `+CHANGEDLINES_HISTORY(...)`, given the
 * coverage of a run and its mutants, and then given each result, which it writes for the next run when the run ends.
 */
class ChangedLinesHistoryTest {
    @TempDir
    lateinit var work: Path

    private val factory: HistoryFactory =
        ServiceLoader.load(HistoryFactory::class.java).single { it.provides().name() == "changedlines_history" }

    private val code =
        mapOf(
            "a/C" to classFile("a/C"),
            "a/D" to classFile("a/D"),
            "t/CTest" to classFile("t/CTest", calls = listOf("a/C", "t/Help")),
            "t/DTest" to classFile("t/DTest", calls = listOf("a/D")),
            "t/Help" to classFile("t/Help")
        )
    private val coverage = mapOf("a/C" to listOf("t/CTest"), "a/D" to listOf("t/DTest"))
    private val mutants = listOf(mutant("a/C", 1), mutant("a/C", 2), mutant("a/D", 1))

    private data class Run(
        val reused: List<String>,
        val history: String
    )

    private fun mutant(
        name: String,
        line: Int
    ): MutationDetails {
        val location = Location(ClassName.fromString(name), "run", "()V")
        return MutationDetails(MutationIdentifier(location, line, "MATH"), "C.kt", "mutant", line, 0)
    }

    private fun coverage(tests: Map<String, List<String>>): CoverageDatabase =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CoverageDatabase::class.java)) { _, method, arguments ->
            if (method.name != "getTestsForClass") throw UnsupportedOperationException(method.name)
            val name = (arguments[0] as ClassName).asInternalName()
            tests[name].orEmpty().map { TestInfo(it.replace('/', '.'), "$it.run()", 1, Optional.empty(), 1) }
        } as CoverageDatabase

    private fun logged(block: () -> Unit): List<Pair<Level, List<Any?>>> {
        val records = mutableListOf<Pair<Level, List<Any?>>>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record.level to record.parameters.orEmpty().toList()
                }

                override fun flush() = Unit

                override fun close() = Unit
            }
        val logger = Logger.getLogger("PIT")
        val level = logger.level
        logger.level = Level.ALL
        logger.addHandler(handler)
        try {
            block()
        } finally {
            logger.removeHandler(handler)
            logger.level = level
        }
        return records
    }

    private fun causes(records: List<Pair<Level, List<Any?>>>): List<Any?> =
        records.filter { [level, parameters] -> level == Level.WARNING && parameters.size == 2 }.map { it.second[1] }

    private fun writer(text: StringWriter): WriterFactory =
        object : WriterFactory {
            private val writer = PrintWriter(text)

            override fun create(): PrintWriter = writer

            override fun close() = writer.close()
        }

    private fun run(
        history: History,
        text: StringWriter,
        tests: Map<String, List<String>>,
        status: DetectionStatus
    ): Run {
        history.initialize()
        history.processCoverage(coverage(tests))
        val reused = history.analyse(mutants)
        val ids = reused.map { it.details.id }.toSet()
        mutants.filter { it.id !in ids }.forEach {
            history.recordResult(MutationResult(it, MutationStatusTestPair(1, status, "t.CTest.run()")))
        }
        reused.forEach(history::recordResult)
        history.close()
        return Run(reused.map { "${it.details.className.asInternalName()}:${it.details.lineNumber}" }, text.toString())
    }

    private fun run(
        earlier: String?,
        classes: Map<String, ByteArray> = code,
        tests: Map<String, List<String>> = coverage,
        fingerprint: String = "f1",
        status: DetectionStatus = DetectionStatus.KILLED
    ): Run {
        val text = StringWriter()
        val graph = { ClassGraph.of(classes, emptyMap()) }
        return run(
            ChangedLinesHistory(fingerprint, graph, writer(text), earlier?.let(::StringReader)),
            text,
            tests,
            status
        )
    }

    @Test
    fun `takes no result without a history and takes each result of an unchanged run from the history`() {
        val first = run(null)

        val second = run(first.history)

        assertThat(first.reused).isEmpty()
        assertThat(second.reused).containsExactly("a/C:1", "a/C:2", "a/D:1")
        assertThat(run(second.history).reused).containsExactly("a/C:1", "a/C:2", "a/D:1")
    }

    @ParameterizedTest
    @EnumSource(names = ["KILLED", "SURVIVED", "NO_COVERAGE", "NON_VIABLE"])
    fun `takes a killed, surviving, uncovered, or invalid mutant from the history`(status: DetectionStatus) {
        val earlier = run(null, status = status).history

        assertThat(run(earlier).reused).containsExactly("a/C:1", "a/C:2", "a/D:1")
    }

    @ParameterizedTest
    @EnumSource(names = ["TIMED_OUT", "RUN_ERROR", "MEMORY_ERROR"])
    fun `takes neither a timed-out mutant nor the end of a minion from the history`(status: DetectionStatus) {
        val earlier = run(null, status = status).history

        assertThat(run(earlier).reused).isEmpty()
    }

    @Test
    fun `runs the mutants of a class again when the class, a test of the class, or a class of the test changed`() {
        val earlier = run(null).history

        val test =
            run(earlier, code + ("t/CTest" to classFile("t/CTest", calls = listOf("a/C"), strings = listOf("x"))))
        val helper = run(earlier, code + ("t/Help" to classFile("t/Help", strings = listOf("changed"))))
        val target = run(earlier, code + ("a/D" to classFile("a/D", strings = listOf("changed"))))

        assertThat(test.reused).containsExactly("a/D:1")
        assertThat(helper.reused).containsExactly("a/D:1")
        assertThat(target.reused).containsExactly("a/C:1", "a/C:2")
    }

    @Test
    fun `runs the mutants of a class again when a test of the class appears or disappears`() {
        val earlier = run(null).history
        val added = code + ("t/NewTest" to classFile("t/NewTest", calls = listOf("a/C")))

        val appeared = run(earlier, added, coverage + ("a/C" to listOf("t/CTest", "t/NewTest")))
        val disappeared = run(appeared.history, code, coverage + ("a/C" to emptyList()))

        assertThat(appeared.reused).containsExactly("a/D:1")
        assertThat(disappeared.reused).containsExactly("a/D:1")
    }

    @Test
    fun `keeps the tests of a reused result for the next run, which runs its mutants again when such a test changes`() {
        val withoutTests = coverage + ("a/D" to emptyList())
        val second = run(run(null).history, tests = withoutTests)
        val changedTest = code + ("t/DTest" to classFile("t/DTest", calls = listOf("a/D"), strings = listOf("x")))

        val third = run(second.history, changedTest, tests = withoutTests)

        assertThat(second.reused).containsExactly("a/C:1", "a/C:2", "a/D:1")
        assertThat(third.reused).containsExactly("a/C:1", "a/C:2")
    }

    @Test
    fun `runs the mutants of a class again and warns when a test ran the class without reaching it in the graph`() {
        val earlier = run(null).history
        lateinit var gap: Run

        val records = logged { gap = run(earlier, tests = coverage + ("a/D" to listOf("t/DTest", "t/CTest"))) }

        assertThat(gap.reused).containsExactly("a/C:1", "a/C:2")
        assertThat(records).contains(Level.WARNING to listOf(NAME, listOf("t/CTest"), "a/D"))
    }

    @Test
    fun `reports how many results it reused and how many classes changed since the run before`() {
        lateinit var first: Run

        val firstRecords = logged { first = run(null) }
        val changedTest = code + ("t/DTest" to classFile("t/DTest", calls = listOf("a/D"), strings = listOf("x")))
        val secondRecords = logged { run(first.history, changedTest) }

        assertThat(firstRecords).contains(Level.INFO to listOf(NAME, 3))
        assertThat(secondRecords).contains(Level.INFO to listOf(NAME, 2, 3, 1))
    }

    @Test
    fun `takes no result and logs the reason when the fingerprint differs or the history cannot be read`() {
        val earlier = run(null).history
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { it.writeObject(URI("https://example.org")) }
        val runs = mutableListOf<Run>()

        val records =
            logged {
                runs += run(earlier, fingerprint = "f2")
                runs += run("f1\nnot base64 at all\n")
                runs += run("f1\n" + Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)) + "\n")
                runs += run("f1\n" + Base64.getEncoder().encodeToString(bytes.toByteArray()) + "\n")
            }

        assertThat(runs).allSatisfy { assertThat(it.reused).isEmpty() }
        assertThat(runs.first().history).startsWith("f2")
        assertThat(records).contains(Level.INFO to listOf(NAME, "f1", "f2"))
        assertThat(causes(records))
            .hasExactlyElementsOfTypes(
                IllegalArgumentException::class.java,
                EOFException::class.java,
                InvalidClassException::class.java
            )
    }

    @Test
    fun `writes nothing when the run ended before its coverage`() {
        val text = StringWriter()
        val history = ChangedLinesHistory("f1", { ClassGraph.of(code, emptyMap()) }, writer(text), null)

        history.initialize()
        history.close()

        assertThat(text.toString()).isEmpty()
    }

    @Test
    fun `is a history that PIT uses only when the features of a run add it`() {
        assertThat(factory.provides().isOnByDefault).isFalse()
        assertThat(factory.provides().description()).isEqualTo(factory.description()).isNotBlank()
        assertThat(factory.provides().params().map { it.name() }).containsExactly("fingerprint")
    }

    @Test
    fun `reads the classes of the class folders of the class path of the run`() {
        val folder = Files.createDirectories(work.resolve("classes"))
        code.forEach { [name, bytes] ->
            Files.createDirectories(folder.resolve(name).parent)
            Files.write(folder.resolve("$name.class"), bytes)
        }
        val classPath = listOf(folder.toString(), work.resolve("library.jar").toString())
        val first = StringWriter()
        run(create(classPath, first, null), first, coverage, DetectionStatus.KILLED)

        val second = StringWriter()
        val withClasses = run(create(classPath, second, first.toString()), second, coverage, DetectionStatus.KILLED)
        val third = StringWriter()
        val withoutClasses = run(create(emptyList(), third, first.toString()), third, coverage, DetectionStatus.KILLED)

        assertThat(withClasses.reused).containsExactly("a/C:1", "a/C:2", "a/D:1")
        assertThat(withoutClasses.reused).isEmpty()
    }

    @Test
    fun `refuses the feature without a fingerprint`() {
        val settings =
            FeatureSelector(
                listOf(FeatureSetting("CHANGEDLINES_HISTORY", ToggleStatus.ACTIVATE, emptyMap())),
                listOf(factory)
            )

        assertThatThrownBy {
            factory.makeHistory(
                HistoryParams(settings, null, ReportOptions()),
                writer(StringWriter()),
                Optional.empty()
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun create(
        classPath: List<String>,
        text: StringWriter,
        earlier: String?
    ): History {
        val setting =
            FeatureSetting("CHANGEDLINES_HISTORY", ToggleStatus.ACTIVATE, mapOf("fingerprint" to listOf("f1")))
        val params =
            HistoryParams(
                FeatureSelector(listOf(setting), listOf(factory)),
                null,
                ReportOptions().apply { classPathElements = classPath }
            )
        return factory.makeHistory(params, writer(text), Optional.ofNullable(earlier?.let(::StringReader)))
    }

    private companion object {
        const val NAME = "CHANGEDLINES_HISTORY"
    }
}
