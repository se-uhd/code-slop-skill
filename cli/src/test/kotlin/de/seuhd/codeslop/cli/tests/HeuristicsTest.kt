package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.hook.HookOutput
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[tests] heuristics` sets whether the errors of a heuristic rule, such as `repeats-production-text` and
 * `checks-calls-not-outcome`, count or are only reported.
 */
class HeuristicsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val path = "src/test/kotlin/OrderTest.kt"
    private val test =
        "import org.mockito.kotlin.verify\n\nclass OrderTest {\n    fun saves() {\n" +
            "        verify(repository, times(2)).save(any())\n        Thread.sleep(10)\n    }\n}\n"

    private fun config(heuristics: String?) =
        Config(Toml.parse(heuristics?.let { "[tests]\nheuristics = \"$it\"\n" }.orEmpty()))

    private fun scan(
        heuristics: String?,
        baseline: Baseline = Baseline(emptyMap())
    ): ScanResult {
        repository.write(path, test)
        return Scanner(repository.root, config(heuristics)).scan(null, baseline)
    }

    @Test
    fun `by default a heuristic rule counts against the baseline like a deterministic one`() {
        val result = scan(null)

        assertThat(result.errors.map { it.rule }).containsExactly("checks-calls-not-outcome", "fixed-sleep")
        assertThat(result.reported).isEmpty()
    }

    @Test
    fun `report leaves the heuristic findings out of the errors and the baseline`() {
        val baseline = Baseline(mapOf(Baseline.Key("checks-calls-not-outcome", path) to 3))

        val result = scan("report", baseline)

        assertThat(result.errors.map { it.rule }).containsExactly("fixed-sleep")
        assertThat(result.reported.map { it.rule to it.line }).containsExactly("checks-calls-not-outcome" to 5)
        assertThat(result.baselineViolations).isEmpty()
    }

    @Test
    fun `the check passes on reported findings alone and shows them as notes`() {
        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val request =
            CheckRequest(repository.root, config("report"), CheckTarget.Files(listOf(Path.of(path))), fix = false)

        val result = TestScanCheck().check(request)

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(result.notes.first()).startsWith("$path:5: [checks-calls-not-outcome] ")
    }

    @Test
    fun `the note after the reported findings is one line that names the setting`() {
        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val request =
            CheckRequest(repository.root, config("report"), CheckTarget.Files(listOf(Path.of(path))), fix = false)

        val notes = TestScanCheck().check(request).notes

        assertThat(notes.drop(1)).singleElement().asString().contains("[tests] heuristics")
    }

    @Test
    fun `with report the Stop hook blocks on a deterministic finding and not on a heuristic one`() {
        repository.write("code-slop.toml", "[tests]\nheuristics = \"report\"\n")
        repository.commit()

        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val heuristic = stop("first")
        repository.write(path, test)
        val deterministic = stop("second")

        assertThat(heuristic.stdout).doesNotContain("\"block\"")
        assertThat(
            deterministic.stdout
        ).contains("\"block\"").contains("[fixed-sleep]").doesNotContain("[checks-calls-not-outcome]")
    }

    // ADR-010 the Stop hook scans only the test files that the edit tools of the session changed
    private fun stop(session: String): HookOutput {
        val dispatcher = Dispatcher(repository.root)
        val file = repository.root.resolve(path)
        val edit = """{"session_id":"$session","tool_name":"Write","tool_input":{"file_path":"$file"}}"""
        dispatcher.handle(HookEvent.parse(edit, repository.root)!!)
        val event = """{"hook_event_name":"Stop","session_id":"$session","cwd":"${repository.root}"}"""
        return dispatcher.handle(HookEvent.parse(event, repository.root)!!)
    }

    @Test
    fun `an unknown value fails the scan`() {
        assertThat(scan("warn").failures).singleElement().asString().contains("heuristics")
    }
}
