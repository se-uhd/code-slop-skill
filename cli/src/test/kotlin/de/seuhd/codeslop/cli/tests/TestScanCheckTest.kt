package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.config.Config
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

    private fun CheckResult.places() = violations.map { it.path to it.line }

    @Test
    fun `scans the given files, or every test file for an empty list`() {
        repository.write(first, sleep)
        repository.write(second, sleep)

        assertThat(check(CheckTarget.Files(listOf(Path.of(first)))).places()).containsExactly(first to 2)
        assertThat(check(CheckTarget.Files(emptyList())).places()).containsExactly(first to 2, second to 2)
        assertThat(check(CheckTarget.Files(emptyList())).violations.first().message).startsWith("[fixed-sleep]")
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
    fun `scans nothing for a commit message`() {
        repository.write(first, sleep)

        assertThat(check(CheckTarget.MessageFile(Path.of("COMMIT_EDITMSG"))).exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `reports a stale baseline entry for the baseline file`() {
        repository.write(first, "fun a() {\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$first\t1\n")

        assertThat(check(CheckTarget.Files(emptyList())).places()).containsExactly(Baseline.DEFAULT_PATH to null)
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        val result = check(CheckTarget.Files(listOf(Path.of(first))))

        assertThat(result.failures).hasSize(1)
        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `runs under the name of its subcommand`() {
        assertThat(TestScanCheck().name).isEqualTo("scan-tests")
    }
}
