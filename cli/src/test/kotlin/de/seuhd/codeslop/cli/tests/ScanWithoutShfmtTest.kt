package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Ended
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.javaProcess
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * The commands that scan tests, each in a JVM whose PATH holds only Git, or Git and a shfmt that fails to read its
 * input. The JVM has the JaCoCo agent of the test JVM, so that the coverage report includes the command.
 */
class ScanWithoutShfmtTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val coverageAgent =
        ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-javaagent:") && "jacoco" in it }

    private fun run(
        vararg args: String,
        failing: Boolean = false
    ): Ended {
        val bin = Files.createTempDirectory(work, "bin")
        val git =
            System
                .getenv("PATH")
                .split(':')
                .map { Path.of(it, "git") }
                .first(Files::isExecutable)
        Files.createSymbolicLink(bin.resolve("git"), git)
        if (failing) {
            val shfmt =
                Files.writeString(bin.resolve("shfmt"), "#!/bin/sh\necho 'read /dev/stdin: fault' >&2\nexit 1\n")
            shfmt.toFile().setExecutable(true)
        }
        val command = listOf("de.seuhd.codeslop.cli.MainKt", *args, "--root", repository.root.toString())
        return javaProcess(coverageAgent + command).apply { environment()["PATH"] = "$bin" }.finish(TIMEOUT)
    }

    private fun Ended.rows() = OutputRows.placesAndKinds(error)

    private fun baseline() = repository.root.resolve(Baseline.DEFAULT_PATH)

    @Test
    fun `scan-tests fails with one row for all shell files when shfmt is missing`() {
        repository.write(FIRST, RETRIES)
        repository.write(SECOND, RETRIES)
        repository.commit()

        val all = run("scan-tests")
        val named = run("scan-tests", SECOND)
        val rows = ByteArrayOutputStream()
        val read = ScanTestsCommand(repository.root, Config.EMPTY, PrintStream(rows), PrintStream(rows))

        assertThat(listOf(all, named).map { it.code }).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(all.rows()).containsExactly(FIRST to UNREAD)
        assertThat(named.rows()).containsExactly(SECOND to UNREAD)
        assertThat(all.output + named.output).doesNotContain(UNREAD)
        assertThat(read.scan(emptyList(), warnings = false)).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds("$rows")).contains("$FIRST:1" to "flaky-test", "$SECOND:1" to "flaky-test")
    }

    @Test
    fun `scan-tests fails with a row for each shell file that a shfmt with an input error does not read`() {
        repository.write(FIRST, RETRIES)
        repository.write(SECOND, RETRIES)
        repository.commit()

        val ended = run("scan-tests", failing = true)

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(ended.rows()).containsExactly(FIRST to UNREAD, SECOND to UNREAD)
    }

    @Test
    fun `scan-tests exits with 1 for a finding in another file and prints the row of the shell file too`() {
        repository.write(KOTLIN, SLEEP)
        repository.write(FIRST, RETRIES)
        repository.commit()

        val ended = run("scan-tests")

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(ended.rows()).contains("$KOTLIN:2" to "fixed-wait", FIRST to UNREAD)
    }

    @Test
    fun `scan-tests needs no shfmt for a repository whose only shell file is no test`() {
        repository.write(KOTLIN, "fun a() {\n}\n")
        repository.write("scripts/deploy.sh", "#!/bin/bash\necho deploy\n")
        repository.commit()

        val ended = run("scan-tests")

        assertThat(ended.code).describedAs(ended.error).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(ended.output + ended.error).doesNotContain(UNREAD)
    }

    @Test
    fun `scan-tests fails for a stub script in shell also without a shell test`() {
        repository.write(KOTLIN, "fun a() {\n}\n")
        repository.write(STUB, "#!/bin/bash\necho ok\n")
        repository.commit()

        val ended = run("scan-tests")

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(ended.rows()).containsExactly(STUB to UNREAD)
    }

    @Test
    fun `scan-tests fails for a helper alone, since only the syntax trees of the tests show whether they load it`() {
        repository.write(FIRST, "load helper\n@test \"a\" {\n  total\n}\n")
        repository.write(HELPER, "total() {\n  echo 3\n}\n")
        repository.commit()

        val ended = run("scan-tests", HELPER)

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(ended.rows()).containsExactly(FIRST to UNREAD)
    }

    @Test
    fun `scan-tests takes no baseline entry of a shell file for stale without shfmt, and still one of another file`() {
        repository.write(KOTLIN, "fun a() {\n}\n")
        repository.write(FIRST, "load helper\n$RETRIES")
        repository.write(HELPER, "total() {\n  echo 3\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nflaky-test,$FIRST,1\nflaky-test,$HELPER,1\n")
        repository.commit()

        val shell = run("scan-tests")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$KOTLIN,1\nflaky-test,$FIRST,1\n")
        val kotlin = run("scan-tests")

        assertThat(shell.code).describedAs(shell.error).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(shell.rows()).containsExactly(FIRST to UNREAD)
        assertThat(kotlin.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(kotlin.rows()).containsExactly(Baseline.DEFAULT_PATH to "stale-baseline-entry", FIRST to UNREAD)
    }

    @ParameterizedTest(name = "shfmt fails = {0}")
    @ValueSource(booleans = [false, true])
    fun `update-baseline writes no baseline and lowers none while shfmt reads no shell file`(failing: Boolean) {
        repository.write(FIRST, RETRIES)
        repository.commit()

        val created = run("update-baseline", failing = failing)
        val written = Files.exists(baseline())
        val entries = "rule,file,count\nflaky-test,$FIRST,1\n"
        repository.write(Baseline.DEFAULT_PATH, entries)
        val lowered = run("update-baseline", failing = failing)

        assertThat(listOf(created, lowered).map { it.code }).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(listOf(created, lowered).map { it.rows() }).containsOnly(listOf(FIRST to UNREAD))
        assertThat(written).isFalse()
        assertThat(Files.readString(baseline())).isEqualTo(entries)
    }

    @ParameterizedTest(name = "shfmt fails = {0}")
    @ValueSource(booleans = [false, true])
    fun `the commands for the hooks keep the note and pass`(failing: Boolean) {
        repository.write(FIRST, "@test \"a\" {\n  run a\n}\n")
        repository.commit()
        repository.write(FIRST, RETRIES)
        repository.commit()
        repository.write(FIRST, RETRIES + "\n")

        val edit = run("check-files", repository.root.resolve(FIRST).toString(), failing = failing)
        val turn = run("check-changed-files", failing = failing)
        val commit = run("scan-commit-tests", "HEAD", failing = failing)

        assertThat(listOf(edit, turn, commit)).allSatisfy {
            assertThat(it.code).describedAs(it.error).isEqualTo(CheckResult.EXIT_CLEAN)
            assertThat(OutputRows.placesAndKinds(it.output + it.error)).contains(FIRST to UNREAD)
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        const val UNREAD = "unread-shell-file"
        const val FIRST = "tests/a.bats"
        const val SECOND = "tests/b.bats"
        const val HELPER = "tests/helper.bash"
        const val STUB = "tests/bin/curl"
        const val KOTLIN = "src/test/kotlin/ATest.kt"
        const val RETRIES = "BATS_TEST_RETRIES=2\n@test \"a\" {\n  [ -f a ]\n}\n"
        const val SLEEP = "fun a() {\n    Thread.sleep(1)\n}\n"
    }
}
