package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `scripts/check-mutation-score.sh` in `/bin/bash` over a repository whose subproject `p` changed line 3 of `a/A.kt`,
 * with stubs of `gradle`, `javap`, and `java` on the `PATH`. The `gradle` stub records each call and writes the report
 * of the first run of PIT, or with `--rerun` the report of the rerun, and an HTML report with each. A rerun without a
 * report writes none, and the rerun exits with the code that a test gives it.
 */
class CheckMutationScoreScriptTest {
    @TempDir
    lateinit var work: Path

    private val script: Path = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/check-mutation-score.sh")

    private val runs: Path get() = work.resolve("runs")

    private lateinit var checkout: Repository

    private class Run(
        val exit: Int,
        val output: String
    )

    private fun stub(
        name: String,
        text: String
    ) {
        val file = Files.createDirectories(work.resolve("bin")).resolve(name)
        Files.writeString(file, "#!/bin/sh\n$text")
        file.toFile().setExecutable(true)
    }

    private fun mutation(
        status: String,
        index: Int,
        type: String = "a.AKt",
        line: Int = 3
    ): String =
        "<mutation detected='${status != "SURVIVED"}' status='$status' numberOfTestsRun='1'><sourceFile>A.kt" +
            "</sourceFile><mutatedClass>$type</mutatedClass><mutatedMethod>f</mutatedMethod><methodDescription>()I" +
            "</methodDescription><lineNumber>$line</lineNumber><mutator>MATH</mutator><indexes><index>$index</index>" +
            "</indexes><blocks><block>0</block></blocks><killingTest/><description>mutant</description></mutation>"

    private fun report(vararg mutations: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<mutations partial=\"true\">\n" +
            mutations.joinToString("") { "$it\n" } + "</mutations>\n"

    private fun run(
        first: String,
        rerun: String?,
        rerunExit: Int = 0
    ): Run {
        checkout = Repository(work.resolve("checkout"))
        checkout.write("p/build.gradle.kts", "plugins { id(\"de.seuhd.codeslop.pitest-conventions\") }\n")
        checkout.write("p/src/main/kotlin/a/A.kt", "package a\n\nfun f() = 1\n")
        checkout.commit()
        val base = checkout.git("rev-parse", "HEAD")
        checkout.write("p/src/main/kotlin/a/A.kt", "package a\n\nfun f() = 2\n")
        checkout.write("p/build/classes/kotlin/main/a/AKt.class", "stub")
        Files.writeString(work.resolve("first.xml"), first)
        rerun?.let { Files.writeString(work.resolve("rerun.xml"), it) }
        stub("java", "echo stub\n")
        stub("javap", "echo 'Compiled from \"A.kt\"'\necho 'public final class a.AKt {'\n")
        stub(
            "gradle",
            $$"printf '%s\\n' \"$*\" >> \"$RUNS\"\n" +
                "case \"$*\" in *:p:pitest*) mkdir -p p/build/reports/pitest\n" +
                "  case \"$*\" in *--rerun*) kind=rerun ;; *) kind=first ;; esac\n" +
                $$"  [ ! -f \"$WORK/$kind.xml\" ] || cp \"$WORK/$kind.xml\" p/build/reports/pitest/mutations.xml\n" +
                $$"  echo \"$kind\" > p/build/reports/pitest/index.html\n" +
                $$"  [ \"$kind\" = first ] || exit $$rerunExit ;; esac\n"
        )
        val ended =
            ProcessBuilder(listOf("/bin/bash", script.toString(), base))
                .directory(checkout.root.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                    environment()["RUNS"] = runs.toString()
                    environment()["WORK"] = work.toString()
                }.finish(TIMEOUT_SECONDS)
        return Run(ended.code, ended.output)
    }

    private fun pitestRuns(): List<String> = Files.readAllLines(runs).filter { ":p:pitest" in it }

    private fun allClasses(output: String): List<Int> =
        output
            .lines()
            .single { it.startsWith("all classes") }
            .removePrefix("all classes")
            .trim()
            .split(Regex("\\s+"))
            .take(COUNTS)
            .map { it.toInt() }

    private fun reportFile(name: String): String =
        Files.readString(checkout.root.resolve("p/build/reports/pitest/$name"))

    @Test
    fun `counts a timeout that does not repeat in the rerun as survived and fails below the threshold`() {
        val run = run(report(mutation("TIMED_OUT", 1), mutation("KILLED", 2)), report(mutation("SURVIVED", 1)))

        assertThat(run.exit).describedAs(run.output).isEqualTo(1)
        assertThat(allClasses(run.output)).containsExactly(2, 1, 1, 0)
        assertThat(reportFile("mutations.xml"))
            .contains("status='SURVIVED'", "status='KILLED'")
            .doesNotContain("TIMED_OUT")
        assertThat(reportFile("index.html").trim()).isEqualTo("first")
    }

    @Test
    fun `reruns only the classes and the lines of the timed-out mutants, without the history`() {
        val killed = mutation("KILLED", 2, type = "a.Other", line = 9)
        run(report(mutation("TIMED_OUT", 1), killed), report(mutation("SURVIVED", 1)))

        val rerun = pitestRuns().last().split(' ')

        assertThat(pitestRuns()).hasSize(2)
        assertThat(rerun).contains("--rerun", "-PpitestLines=build/pitest-lines/p.rerun", "-PpitestTargets=a.AKt")
        assertThat(rerun).contains("-PmutationThreshold=0", "-PtestStrengthThreshold=0")
        assertThat(rerun).noneMatch { it.startsWith("-PpitestHistory") }
        assertThat(Files.readAllLines(checkout.root.resolve("build/pitest-lines/p.rerun")))
            .containsExactly("a/A.kt 3")
    }

    @Test
    fun `fails and keeps the report of the first run when the rerun fails`() {
        val run = run(report(mutation("TIMED_OUT", 1), mutation("KILLED", 2)), report(mutation("SURVIVED", 1)), 1)

        assertThat(run.exit).describedAs(run.output).isEqualTo(1)
        assertThat(allClasses(run.output)).containsExactly(2, 2, 0, 0)
        assertThat(reportFile("mutations.xml")).contains("status='TIMED_OUT'", "status='KILLED'")
    }

    @ParameterizedTest
    @NullAndEmptySource
    fun `fails and keeps the report of the first run when the rerun writes no report or an empty one`(rerun: String?) {
        val run = run(report(mutation("TIMED_OUT", 1), mutation("KILLED", 2)), rerun)

        assertThat(run.exit).describedAs(run.output).isEqualTo(1)
        assertThat(allClasses(run.output)).containsExactly(2, 2, 0, 0)
        assertThat(reportFile("mutations.xml")).contains("status='TIMED_OUT'", "status='KILLED'")
    }

    @Test
    fun `counts a timeout that repeats in the rerun as killed`() {
        val run = run(report(mutation("TIMED_OUT", 1), mutation("KILLED", 2)), report(mutation("TIMED_OUT", 1)))

        assertThat(run.exit).describedAs(run.output).isZero()
        assertThat(pitestRuns()).hasSize(2)
        assertThat(allClasses(run.output)).containsExactly(2, 2, 0, 0)
    }

    @Test
    fun `takes the status of the rerun for a mutant whose minion ended with an error, as for a timed-out one`() {
        val lost = mutation("RUN_ERROR", 1, type = "a.Lost", line = 9)
        val first = report(lost, mutation("RUN_ERROR", 2), mutation("TIMED_OUT", 3), mutation("KILLED", 4))
        val survived = mutation("SURVIVED", 1, type = "a.Lost", line = 9)

        val run = run(first, report(survived, mutation("RUN_ERROR", 2), mutation("KILLED", 3)))

        assertThat(run.exit).describedAs(run.output).isEqualTo(1)
        assertThat(allClasses(run.output)).containsExactly(4, 3, 1, 0)
        assertThat(pitestRuns()).hasSize(2)
        assertThat(pitestRuns().last().split(' ')).contains("-PpitestTargets=a.AKt,a.Lost")
        assertThat(Files.readAllLines(checkout.root.resolve("build/pitest-lines/p.rerun")))
            .containsExactly("a/A.kt 3", "a/A.kt 9")
    }

    @Test
    fun `runs PIT again for a lost minion alone, and counts one that repeats as killed`() {
        val run = run(report(mutation("RUN_ERROR", 1), mutation("KILLED", 2)), report(mutation("RUN_ERROR", 1)))

        assertThat(run.exit).describedAs(run.output).isZero()
        assertThat(pitestRuns()).hasSize(2)
        assertThat(allClasses(run.output)).containsExactly(2, 2, 0, 0)
    }

    @Test
    fun `fails when the rerun has no result for a timed-out mutant`() {
        val run = run(report(mutation("TIMED_OUT", 1), mutation("KILLED", 2)), report(mutation("KILLED", 2)))

        assertThat(run.exit).isEqualTo(1)
        assertThat(reportFile("mutations.xml")).contains("status='TIMED_OUT'")
    }

    @Test
    fun `runs PIT once without a timeout and checks the thresholds over the statuses of the table`() {
        val run = run(report(mutation("KILLED", 1), mutation("SURVIVED", 2)), report())

        assertThat(run.exit).describedAs(run.output).isEqualTo(1)
        assertThat(pitestRuns()).hasSize(1)
        assertThat(allClasses(run.output)).containsExactly(2, 1, 1, 0)
    }

    private companion object {
        const val TIMEOUT_SECONDS = 120L
        const val COUNTS = 4
    }
}
