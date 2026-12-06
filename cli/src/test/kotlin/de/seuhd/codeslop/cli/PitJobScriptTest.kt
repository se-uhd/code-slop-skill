package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `scripts/pit-job.sh` in `/bin/bash` with stubs on the `PATH`, since a `bash` of a version manager can put its own
 * `java` first. The `gradle` records each run and reports a lost minion in as many runs as the test asks for. `java`
 * records each call of code-slop and chooses no class, and `git` names a commit. Each run passes `--rerun` after each
 * PIT task, so that Gradle runs PIT again instead of taking the task as up to date.
 */
class PitJobScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/pit-job.sh")

    private val runs: Path get() = work.resolve("runs")

    private val calls: Path get() = work.resolve("calls")

    private val checkout: Path get() = Files.createDirectories(work.resolve("checkout"))

    private val reports: Path get() = checkout.resolve("build/pit-reports")

    private fun stub(
        name: String,
        text: String
    ) {
        val file = Files.createDirectories(work.resolve("bin")).resolve(name)
        Files.writeString(file, "#!/bin/sh\n$text")
        file.toFile().setExecutable(true)
    }

    private fun run(
        mode: String = "changed",
        lostRuns: Int = 0
    ): Int {
        stub(
            "gradle",
            $$"printf '%s\\n' \"$*\" >> \"$RUNS\"\n" +
                $$"if [ \"$(grep -c '' \"$RUNS\")\" -le \"$LOST\" ]; then echo '$$LOST_MINION'; fi\n"
        )
        stub("java", $$"printf '%s\\n' \"$@\" >> \"$CALLS\"\necho none\n")
        stub("git", "echo $COMMIT\n")
        val process =
            ProcessBuilder("/bin/bash", script.toString(), mode, ":detekt:pitest :models:pitest")
                .directory(checkout.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                    environment()["RUNS"] = runs.toString()
                    environment()["LOST"] = lostRuns.toString()
                    environment()["CALLS"] = calls.toString()
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { output }
        return process.exitValue()
    }

    private fun arguments(): List<List<String>> = Files.readAllLines(runs).map { it.split(' ') }

    private fun reportOfFullRun(mise: String?) {
        Files.createDirectories(reports)
        Files.writeString(reports.resolve("commit"), "$COMMIT\n")
        mise?.let { Files.writeString(reports.resolve("mise.toml"), it) }
        listOf("detekt", "models").forEach {
            Files.writeString(reports.resolve("$it.xml"), "<mutations/>\n")
            Files.writeString(reports.resolve("$it.unmutated"), "")
        }
    }

    private fun ignoredFiles(): List<List<String>> {
        val lines = Files.readAllLines(calls)
        return lines.indices.filter { lines[it] == "--ignore" }.map { lines[it + 1].split(',') }
    }

    @Test
    fun `runs PIT once when no minion dies`() {
        val exit = run(lostRuns = 0)

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(RERUN_BOTH)
    }

    @Test
    fun `runs PIT again with the rerun option after a run that lost a minion`() {
        val exit = run(lostRuns = 1)

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(RERUN_BOTH, RERUN_BOTH)
    }

    @Test
    fun `fails when PIT loses a minion in the second run too`() {
        val exit = run(lostRuns = 2)

        assertThat(exit).isEqualTo(1)
        assertThat(arguments()).containsExactly(RERUN_BOTH, RERUN_BOTH)
    }

    @Test
    fun `keeps the commit and the mise toml of a full run next to its report`() {
        Files.writeString(checkout.resolve("mise.toml"), MISE)
        listOf("detekt", "models").forEach {
            val report = Files.createDirectories(checkout.resolve("$it/build/reports/pitest"))
            Files.writeString(report.resolve("mutations.xml"), "<mutations/>\n")
        }

        val exit = run(mode = "full")

        assertThat(exit).isZero()
        assertThat(reports.resolve("commit")).hasContent(COMMIT)
        assertThat(reports.resolve("mise.toml")).hasContent(MISE)
    }

    @Test
    fun `ignores a change of mise toml in comments, blank lines, and the pins of the unread tools`() {
        reportOfFullRun(MISE)
        val changed =
            MISE
                .replace("2026-12_rev3", "2026-12_rev4")
                .replace("1.7.12", "1.7.13")
                .replace("# The JDK of the build", "# The JDK of the build and of the tests\n")
        Files.writeString(checkout.resolve("mise.toml"), changed)

        val exit = run()

        assertThat(exit).isZero()
        assertThat(ignoredFiles()).hasSize(2).allSatisfy { assertThat(it).contains("mise.toml") }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "temurin-25.0.5.1+2.0.LTS | temurin-25.0.6+1.0.LTS",
            "sha256:1111 | sha256:2222",
            "CODE_SLOP_JAR = \"{{config_root}}/cli/build/libs\" | _.path = [\"{{config_root}}/scripts/bin\"]"
        ]
    )
    fun `reads a change of mise toml in a tool, an option of a tool, or the environment`(
        old: String,
        new: String
    ) {
        reportOfFullRun(MISE)
        Files.writeString(checkout.resolve("mise.toml"), MISE.replace(old, new))

        val exit = run()

        assertThat(exit).isZero()
        assertThat(ignoredFiles()).hasSize(2).allSatisfy { assertThat(it).doesNotContain("mise.toml") }
    }

    @Test
    fun `reads a change of mise toml in a key of another table that has the name of an unread tool`() {
        reportOfFullRun(MISE)
        Files.writeString(checkout.resolve("mise.toml"), "${MISE}shellcheck = \"on\"\n")

        val exit = run()

        assertThat(exit).isZero()
        assertThat(ignoredFiles()).hasSize(2).allSatisfy { assertThat(it).doesNotContain("mise.toml") }
    }

    @Test
    fun `reads a change of mise toml with a multi-line string, even when only a line like a comment changes`() {
        val multiLine = "${MISE}JAVA_TOOL_OPTIONS = '''\n# -Xmx1g\n'''\n"
        reportOfFullRun(multiLine)
        Files.writeString(checkout.resolve("mise.toml"), multiLine.replace("# -Xmx1g", "# -Xmx2g"))

        val exit = run()

        assertThat(exit).isZero()
        assertThat(ignoredFiles()).hasSize(2).allSatisfy { assertThat(it).doesNotContain("mise.toml") }
    }

    @Test
    fun `reads a change of mise toml when the report has no copy of it`() {
        reportOfFullRun(mise = null)
        Files.writeString(checkout.resolve("mise.toml"), MISE)

        val exit = run()

        assertThat(exit).isZero()
        assertThat(ignoredFiles()).hasSize(2).allSatisfy { assertThat(it).doesNotContain("mise.toml") }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val LOST_MINION = "PIT >> SEVERE : Minion did not start or died during analysis."
        const val COMMIT = "0123456789abcdef0123456789abcdef01234567"
        val RERUN_BOTH = listOf(":detekt:pitest", "--rerun", ":models:pitest", "--rerun")
        val MISE =
            """
            [tools]
            # The JDK of the build
            java = 'temurin-25.0.5.1+2.0.LTS'
            actionlint = '1.7.12'
            "http:code-slop-cli" = { version = "2026-12_rev3", url = "https://example.org/{{ version }}.jar" }
            "http:tla2tools" = { version = "1.7.4", checksum = "sha256:1111" }

            [env]
            CODE_SLOP_JAR = "{{config_root}}/cli/build/libs"
            """.trimIndent() + "\n"
    }
}
