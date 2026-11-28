package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `scripts/pit-job.sh` with a `gradle` on the `PATH` that records the arguments of each run and reports a lost minion
 * in as many runs as the test asks for. Each run passes `--rerun` after each PIT task, so that Gradle runs PIT again
 * instead of taking the task as up to date.
 */
class PitJobScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/pit-job.sh")

    private val runs: Path get() = work.resolve("runs")

    private fun run(lostRuns: Int): Int {
        val bin = Files.createDirectories(work.resolve("bin"))
        val gradle = bin.resolve("gradle")
        Files.writeString(
            gradle,
            "#!/bin/sh\nprintf '%s\\n' \"\$*\" >> \"\$RUNS\"\n" +
                "if [ \"\$(grep -c '' \"\$RUNS\")\" -le \"\$LOST\" ]; then echo '$LOST_MINION'; fi\n"
        )
        gradle.toFile().setExecutable(true)
        val process =
            ProcessBuilder("bash", script.toString(), "changed", ":detekt:pitest :models:pitest")
                .directory(Files.createDirectories(work.resolve("checkout")).toFile())
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "$bin:/usr/bin:/bin"
                    environment()["RUNS"] = runs.toString()
                    environment()["LOST"] = lostRuns.toString()
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { output }
        return process.exitValue()
    }

    private fun arguments(): List<List<String>> = Files.readAllLines(runs).map { it.split(' ') }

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

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val LOST_MINION = "PIT >> SEVERE : Minion did not start or died during analysis."
        val RERUN_BOTH = listOf(":detekt:pitest", "--rerun", ":models:pitest", "--rerun")
    }
}
