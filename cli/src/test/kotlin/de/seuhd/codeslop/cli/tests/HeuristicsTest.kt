package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.TurnEnd
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `[tests] heuristics` sets whether the errors of a heuristic rule, such as `fragile-test` and
 * `overcoupled-test`, count or are only reported.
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

        assertThat(result.errors.map { it.rule }).containsExactly("overcoupled-test", "fixed-wait")
        assertThat(result.reported).isEmpty()
    }

    @Test
    fun `report leaves the heuristic findings out of the errors and the baseline`() {
        val baseline = Baseline(mapOf(Baseline.Key("overcoupled-test", path) to 3))

        val result = scan("report", baseline)

        assertThat(result.errors.map { it.rule }).containsExactly("fixed-wait")
        assertThat(result.reported.map { it.rule to it.line }).containsExactly("overcoupled-test" to 5)
        assertThat(result.baselineIssues).isEmpty()
    }

    @Test
    fun `the check passes on reported findings alone and shows them as notes`() {
        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val request =
            CheckRequest(repository.root, config("report"), CheckTarget.Files(listOf(Path.of(path))))

        val result = TestScanCheck().check(request)

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(result.notes.first()).startsWith("$path:5: [overcoupled-test] ")
    }

    @Test
    fun `the note after the reported findings is one line that names the setting`() {
        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val request =
            CheckRequest(repository.root, config("report"), CheckTarget.Files(listOf(Path.of(path))))

        val notes = TestScanCheck().check(request).notes

        assertThat(
            OutputRows.kinds(notes.joinToString("\n"))
        ).containsExactly("overcoupled-test", "reported-issue-count")
        assertThat(notes.last()).contains("[tests] heuristics")
    }

    @Test
    fun `with report check-changed-files blocks on a deterministic finding and not on a heuristic one`() {
        repository.write("code-slop.toml", "[tests]\nheuristics = \"report\"\n")
        repository.commit()

        repository.write(path, test.replace("        Thread.sleep(10)\n", ""))
        val heuristic = TurnEnd(listOf(repository.root)).check(null)
        repository.write(path, test)
        val deterministic = TurnEnd(listOf(repository.root)).check(null)

        assertThat(heuristic.blocks).isFalse()
        assertThat(deterministic.blocks).isTrue()
        assertThat(
            deterministic.worktrees.values
                .single()
                .issues
                .joinToString()
        ).contains("[fixed-wait]")
            .doesNotContain("[overcoupled-test]")
    }

    @Test
    fun `an unknown value fails the scan`() {
        val failures = scan("warn").failures

        assertThat(OutputRows.kinds(failures.joinToString("\n"))).containsExactly(Scanner.INVALID_SETTING)
        assertThat(failures.single()).contains("heuristics")
    }
}
