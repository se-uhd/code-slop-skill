package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * `scripts/run-pitest-job.sh` in `/bin/bash` with a `gradle` stub on the `PATH`, which records each run and reports a
 * lost minion in as many runs as the test sets. Each run passes `--rerun` after each PIT task, so that Gradle runs PIT
 * again instead of treating the task as up to date.
 */
class RunPitestJobScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/run-pitest-job.sh")

    private val runs: Path get() = work.resolve("runs")

    private val checkout: Path get() = Files.createDirectories(work.resolve("checkout"))

    private fun run(
        lostRuns: Int = 0,
        job: List<String> = listOf(":detekt:pitest :pitest-changed-lines-plugin:pitest")
    ): Int {
        val gradle = Files.createDirectories(work.resolve("bin")).resolve("gradle")
        Files.writeString(
            gradle,
            "#!/bin/sh\n" + $$"printf '%s\\n' \"$*\" >> \"$RUNS\"\n" +
                $$"if [ \"$(grep -c '' \"$RUNS\")\" -le \"$LOST\" ]; then echo '$$LOST_MINION'; fi\n"
        )
        gradle.toFile().setExecutable(true)
        return ProcessBuilder(listOf("/bin/bash", script.toString()) + job)
            .directory(checkout.toFile())
            .redirectErrorStream(true)
            .apply {
                environment().clear()
                environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                environment()["RUNS"] = runs.toString()
                environment()["LOST"] = lostRuns.toString()
            }.finish(TIMEOUT_SECONDS)
            .code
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

    @Test
    fun `limits PIT to the packages of the job, or to every package except those of the other jobs`() {
        val included = run(job = listOf(":cli:pitest", "catalog hook"))
        val excluded = run(job = listOf(":cli:pitest", "", "checks tests"))

        assertThat(listOf(included, excluded)).containsOnly(0)
        assertThat(arguments()).containsExactly(
            listOf(":cli:pitest", "--rerun", "-PpitestTargets=$PACKAGE.catalog.*,$PACKAGE.hook.*"),
            listOf(":cli:pitest", "--rerun", "-PpitestExcluded=$PACKAGE.checks.*,$PACKAGE.tests.*")
        )
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val LOST_MINION = "PIT >> SEVERE : Minion did not start or died during analysis."
        const val PACKAGE = "de.seuhd.codeslop.cli"
        val RERUN_BOTH = listOf(":detekt:pitest", "--rerun", ":pitest-changed-lines-plugin:pitest", "--rerun")
    }
}
