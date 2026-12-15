package de.seuhd.codeslop.cli

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `scripts/pit-job.sh` in `/bin/bash` with stubs on the `PATH`, because a `bash` from a version manager can put its own
 * `java` first. The `gradle` stub records each run and reports a lost minion in as many runs as the test asks for. The
 * `java` stub records each code-slop call and prints the classes that the test sets, `none` by default. Each run passes
 * `--rerun` after each PIT task, so that Gradle runs PIT again instead of treating the task as up to date.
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
        mode: String = "full",
        lostRuns: Int = 0,
        printed: String = "none",
        shard: String? = null,
        third: String? = null,
        key: String? = null
    ): Int {
        stub(
            "gradle",
            $$"printf '%s\\n' \"$*\" >> \"$RUNS\"\n" +
                $$"if [ \"$(grep -c '' \"$RUNS\")\" -le \"$LOST\" ]; then echo '$$LOST_MINION'; fi\n"
        )
        stub("java", $$"printf '%s\\n' \"$@\" >> \"$CALLS\"\necho \"$PRINTED\"\n")
        val process =
            ProcessBuilder(
                listOf("/bin/bash", script.toString(), mode, ":detekt:pitest :models:pitest") + listOfNotNull(third)
            ).directory(checkout.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                    environment()["RUNS"] = runs.toString()
                    environment()["LOST"] = lostRuns.toString()
                    environment()["CALLS"] = calls.toString()
                    environment()["PRINTED"] = printed
                    shard?.let { environment()["PIT_SHARD"] = it }
                    key?.let { environment()["PIT_REPORT_KEY"] = it }
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { output }
        return process.exitValue()
    }

    private fun arguments(): List<List<String>> = Files.readAllLines(runs).map { it.split(' ') }

    private fun valuesOf(option: String): List<String> {
        val lines = Files.readAllLines(calls)
        return lines.indices.filter { lines[it] == option }.map { lines[it + 1] }
    }

    private fun pitReports() {
        listOf("detekt", "models").forEach {
            val report = Files.createDirectories(checkout.resolve("$it/build/reports/pitest"))
            Files.writeString(report.resolve("mutations.xml"), "<mutations>$it</mutations>\n")
        }
    }

    private fun part(
        name: String,
        mutation: String,
        classes: String,
        key: String = KEY
    ) {
        val part = Files.createDirectories(checkout.resolve("build/pit-parts/$name"))
        Files.writeString(part.resolve("key"), "$key\n")
        listOf("detekt", "models").forEach {
            Files.writeString(
                part.resolve("$it.xml"),
                "<?xml version=\"1.0\"?>\n<mutations partial=\"true\">\n$mutation\n</mutations>\n"
            )
            Files.writeString(part.resolve("$it.classes"), "$classes\n")
        }
    }

    @Test
    fun `runs PIT once when no minion dies`() {
        pitReports()

        val exit = run(lostRuns = 0)

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(RERUN_BOTH)
    }

    @Test
    fun `runs PIT again with the rerun option after a run that lost a minion`() {
        pitReports()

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
    fun `keeps the report of each subproject of a full run and the key of the report that it split by`() {
        pitReports()

        val exit = run(key = KEY)

        assertThat(exit).isZero()
        assertThat(reports.resolve("detekt.xml")).hasContent("<mutations>detekt</mutations>")
        assertThat(reports.resolve("models.xml")).hasContent("<mutations>models</mutations>")
        assertThat(reports.resolve("key")).hasContent(KEY)
    }

    @Test
    fun `refuses a mode other than full, merge, and dependencies`() {
        val exit = run(mode = "changed")

        assertThat(exit).isEqualTo(64)
        assertThat(runs).doesNotExist()
    }

    @Test
    fun `runs PIT over the classes of its shard in a full run and keeps the report of the shard`() {
        pitReports()

        val exit = run(printed = "a.B", shard = "2/3", key = KEY)

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(
            listOf(":cli:shadowJar", ":detekt:testClasses", ":models:testClasses"),
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.B"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.B")
        )
        assertThat(valuesOf("--shard")).containsExactly("2/3", "2/3")
        assertThat(valuesOf("--include")).containsExactly("", "")
        assertThat(reports.resolve("key")).hasContent(KEY)
        assertThat(reports.resolve("detekt.classes")).hasContent("a.B")
        assertThat(reports.resolve("detekt.xml")).hasContent("<mutations>detekt</mutations>")
    }

    @Test
    fun `keeps an empty report for a subproject without a class in the shard`() {
        val exit = run(shard = "3/3")

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(listOf(":cli:shadowJar", ":detekt:testClasses", ":models:testClasses"))
        assertThat(reports.resolve("detekt.xml")).hasContent("<mutations/>")
        assertThat(reports.resolve("models.classes")).hasContent("none")
        assertThat(Files.readString(reports.resolve("key"))).isBlank()
    }

    @Test
    fun `merges the reports of the shards of a job into the report of the job`() {
        part("pit-part-cli-1", "<mutation status='KILLED'>a</mutation>", "a.B,a.C")
        part("pit-part-cli-2", "<mutation status='SURVIVED'>b</mutation>", "a.D")
        part("pit-part-cli-3", "", "none")

        val exit = run(mode = "merge", third = "3")

        assertThat(exit).isZero()
        assertThat(Files.readAllLines(reports.resolve("detekt.xml")))
            .containsExactly(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<mutations partial=\"true\">",
                "<mutation status='KILLED'>a</mutation>",
                "<mutation status='SURVIVED'>b</mutation>",
                "</mutations>"
            )
    }

    @Test
    fun `merges the report of a job of one shard that download-artifact puts into the folder of the parts`() {
        part("", "<mutation status='KILLED'>a</mutation>", "a.B")
        val ofTwoShards = run(mode = "merge", third = "2")

        val ofOneShard = run(mode = "merge", third = "1")

        assertThat(ofTwoShards).isEqualTo(1)
        assertThat(ofOneShard).isZero()
        assertThat(Files.readAllLines(reports.resolve("detekt.xml")))
            .contains("<mutation status='KILLED'>a</mutation>")
    }

    @Test
    fun `refuses to merge the reports of a missing shard`() {
        val none = run(mode = "merge", third = "1")
        part("pit-part-cli-1", "<mutation>a</mutation>", "a.B")

        val missing = run(mode = "merge", third = "2")

        assertThat(listOf(none, missing)).containsOnly(1)
        assertThat(reports).doesNotExist()
    }

    @Test
    fun `refuses to merge the reports of shards that split by different reports or ran a class twice`() {
        part("pit-part-cli-1", "<mutation>a</mutation>", "a.B")
        part("pit-part-cli-2", "<mutation>b</mutation>", "a.C", key = "pit-report-cli-lang-0-2")
        val keys = run(mode = "merge", third = "2")
        part("pit-part-cli-2", "<mutation>b</mutation>", "a.C,a.B")

        val twice = run(mode = "merge", third = "2")
        part("pit-part-cli-2", "<mutation>b</mutation>", "a.C")

        assertThat(listOf(keys, twice)).containsOnly(1)
        assertThat(reports).doesNotExist()
        assertThat(run(mode = "merge", third = "2")).isZero()
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val LOST_MINION = "PIT >> SEVERE : Minion did not start or died during analysis."
        const val KEY = "pit-report-cli-lang-0-1"
        val RERUN_BOTH = listOf(":detekt:pitest", "--rerun", ":models:pitest", "--rerun")
    }
}
