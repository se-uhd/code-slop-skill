package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Commands
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class TestScanCheckTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val first = "src/test/kotlin/ATest.kt"
    private val second = "src/test/kotlin/BTest.kt"
    private val sleep = "fun a() {\n    Thread.sleep(1)\n}\n"

    private fun check(target: CheckTarget) = TestScanCheck().check(CheckRequest(repository.root, Config.EMPTY, target))

    private fun CheckResult.places() = issues.map { it.path to it.line }

    @Test
    fun `scans the given files, or every test file for an empty list`() {
        repository.write(first, sleep)
        repository.write(second, sleep)

        assertThat(check(CheckTarget.Files(listOf(Path.of(first)))).places()).containsExactly(first to 2)
        assertThat(check(CheckTarget.Files(emptyList())).places()).containsExactly(first to 2, second to 2)
        assertThat(check(CheckTarget.Files(emptyList())).issues.map { it.kind }).containsOnly("fixed-wait")
    }

    @Test
    fun `scans the files of a commit that still exist`() {
        repository.write(first, sleep)
        repository.commit()
        val initial = check(CheckTarget.Commits("HEAD^!"))
        repository.git("rm", "-q", first)
        repository.write(second, sleep)
        repository.commit()
        repository.write("src/test/kotlin/CTest.kt", sleep)

        val result = check(CheckTarget.Commits("HEAD^!"))

        assertThat(initial.places()).containsExactly(first to 2)
        assertThat(result.places()).containsExactly(second to 2)
        assertThat(result.failures).isEmpty()
    }

    @Test
    fun `gives a baseline finding without a path as a finding without a path, which prints it once`() {
        val baselineIssue = Issue("", null, "the baseline allows more", kind = "stale-baseline-entry")
        val scan = ScanResult(emptyList(), emptyList(), emptyList(), listOf(baselineIssue), emptyList())

        val issue = TestScanCheck.toResult(scan).issues.single()

        assertThat(issue.path).isEmpty()
        assertThat(issue.toString()).isEqualTo("[stale-baseline-entry] the baseline allows more")
    }

    @Test
    fun `reports a stale baseline entry for the baseline file`() {
        repository.write(first, "fun a() {\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$first,1\n")

        val result = check(CheckTarget.Files(emptyList()))

        assertThat(result.places()).containsExactly(Baseline.DEFAULT_PATH to null)
        assertThat(result.issues.map { it.kind }).containsExactly("stale-baseline-entry")
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        val result = check(CheckTarget.Files(listOf(Path.of(first))))

        assertThat(OutputRows.placesAndKinds(result.failures.joinToString("\n")))
            .containsExactly(first to "unreadable-test-file")
        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `runs under the name of its subcommand`() {
        assertThat(TestScanCheck().name).isEqualTo("scan-tests").isIn(Commands.ALL.map { it.name })
    }
}
