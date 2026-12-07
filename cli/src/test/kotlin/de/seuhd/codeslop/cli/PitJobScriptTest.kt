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
 * records each call of code-slop, prints the classes of the test, `none` by default, and writes its test classes to
 * the file of `--tests-file`. `git` names a commit. Each run passes `--rerun` after each PIT task, so that Gradle
 * runs PIT again instead of taking the task as up to date.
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
        lostRuns: Int = 0,
        printed: String = "none",
        tests: String = "",
        shard: String? = null,
        third: String? = null,
        key: String? = null
    ): Int {
        stub(
            "gradle",
            $$"printf '%s\\n' \"$*\" >> \"$RUNS\"\n" +
                $$"if [ \"$(grep -c '' \"$RUNS\")\" -le \"$LOST\" ]; then echo '$$LOST_MINION'; fi\n"
        )
        stub(
            "java",
            $$"printf '%s\\n' \"$@\" >> \"$CALLS\"\n" +
                $$"next=\nfor arg in \"$@\"; do\n" +
                $$"  if [ \"$next\" = tests ]; then printf '%s' \"$TESTS\" > \"$arg\"; fi\n" +
                $$"  next=\n  if [ \"$arg\" = --tests-file ]; then next=tests; fi\n" +
                $$"done\necho \"$PRINTED\"\n"
        )
        stub("git", "echo $COMMIT\n")
        val command =
            listOf("/bin/bash", script.toString(), mode, ":detekt:pitest :models:pitest") + listOfNotNull(third)
        val process =
            ProcessBuilder(command)
                .directory(checkout.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment()["PATH"] = "${work.resolve("bin")}:/usr/bin:/bin"
                    environment()["RUNS"] = runs.toString()
                    environment()["LOST"] = lostRuns.toString()
                    environment()["CALLS"] = calls.toString()
                    environment()["PRINTED"] = printed
                    environment()["TESTS"] = tests
                    shard?.let { environment()["PIT_SHARD"] = it }
                    key?.let { environment()["PIT_REPORT_KEY"] = it }
                }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { output }
        return process.exitValue()
    }

    private fun arguments(): List<List<String>> = Files.readAllLines(runs).map { it.split(' ') }

    private fun reportOfFullRun(
        mise: String?,
        reads: Boolean = false
    ) {
        Files.createDirectories(reports)
        Files.writeString(reports.resolve("commit"), "$COMMIT\n")
        mise?.let { Files.writeString(reports.resolve("mise.toml"), it) }
        listOf("detekt", "models").forEach {
            Files.writeString(reports.resolve("$it.xml"), "<mutations/>\n")
            Files.writeString(reports.resolve("$it.unmutated"), "")
            if (reads) Files.writeString(reports.resolve("$it.reads"), "a.ReadTest\tdocs/design.md\n")
        }
    }

    private fun valuesOf(option: String): List<String> {
        val lines = Files.readAllLines(calls)
        return lines.indices.filter { lines[it] == option }.map { lines[it + 1] }
    }

    private fun ignoredFiles(): List<List<String>> = valuesOf("--ignore").map { it.split(',') }

    private fun pitReports() {
        listOf("detekt", "models").forEach {
            val report = Files.createDirectories(checkout.resolve("$it/build/reports/pitest"))
            Files.writeString(report.resolve("mutations.xml"), "<mutations/>\n")
        }
    }

    private fun part(
        name: String,
        mutation: String,
        unmutated: String,
        classes: String,
        commit: String = COMMIT,
        key: String = KEY
    ) {
        val part = Files.createDirectories(checkout.resolve("build/pit-parts/$name"))
        Files.writeString(part.resolve("commit"), "$commit\n")
        Files.writeString(part.resolve("key"), "$key\n")
        Files.writeString(part.resolve("mise.toml"), MISE)
        listOf("detekt", "models").forEach {
            Files.writeString(
                part.resolve("$it.xml"),
                "<?xml version=\"1.0\"?>\n<mutations partial=\"true\">\n$mutation\n</mutations>\n"
            )
            Files.writeString(part.resolve("$it.unmutated"), unmutated)
            Files.writeString(part.resolve("$it.classes"), "$classes\n")
        }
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
    fun `runs PIT over the classes of its shard in a full run and keeps the report of the shard`() {
        Files.writeString(checkout.resolve("mise.toml"), MISE)
        pitReports()

        val exit = run(mode = "full", printed = "a.B", shard = "2/3", key = KEY)

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(
            listOf(":cli:shadowJar", ":detekt:testClasses", ":models:testClasses"),
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.B"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.B")
        )
        assertThat(valuesOf("--shard")).containsExactly("2/3", "2/3")
        assertThat(valuesOf("--list-unmutated").size).isEqualTo(2)
        assertThat(valuesOf("--include")).containsExactly("", "", "a.B", "a.B")
        assertThat(reports.resolve("commit")).hasContent(COMMIT)
        assertThat(reports.resolve("key")).hasContent(KEY)
        assertThat(reports.resolve("detekt.classes")).hasContent("a.B")
    }

    @Test
    fun `keeps an empty report for a subproject without a class in the shard`() {
        Files.writeString(checkout.resolve("mise.toml"), MISE)

        val exit = run(mode = "full", shard = "3/3")

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(listOf(":cli:shadowJar", ":detekt:testClasses", ":models:testClasses"))
        assertThat(reports.resolve("detekt.xml")).hasContent("<mutations/>")
        assertThat(reports.resolve("models.unmutated")).isEmptyFile()
        assertThat(reports.resolve("models.classes")).hasContent("none")
        assertThat(Files.readString(reports.resolve("key"))).isBlank()
    }

    @Test
    fun `passes the shard to the choice, and runs the classes of the shard without a report`() {
        reportOfFullRun(MISE)
        Files.writeString(checkout.resolve("mise.toml"), MISE)
        run(shard = "1/2")
        val choice = valuesOf("--shard")
        reports.toFile().deleteRecursively()

        val exit = run(printed = "a.C", shard = "1/2")

        assertThat(choice).containsExactly("1/2", "1/2")
        assertThat(exit).isZero()
        assertThat(arguments().filter { it.first().endsWith(":pitest") }).containsExactly(
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.C"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.C")
        )
    }

    @Test
    fun `merges the reports of the shards of a job into the report of the job`() {
        part("pit-part-cli-1", "<mutation status='KILLED'>a</mutation>", "a.B\na.C\n", "a.B,a.C")
        part("pit-part-cli-2", "<mutation status='SURVIVED'>b</mutation>", "a.C\n", "a.D")
        part("pit-part-cli-3", "", "", "none")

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
        assertThat(Files.readAllLines(reports.resolve("models.unmutated"))).containsExactly("a.B", "a.C")
        assertThat(reports.resolve("commit")).hasContent(COMMIT)
        assertThat(reports.resolve("mise.toml")).hasContent(MISE)
        assertThat(reports.resolve("detekt.reads")).doesNotExist()
    }

    @Test
    fun `merges the report of a job of one shard that download-artifact puts into the folder of the parts`() {
        part("", "<mutation status='KILLED'>a</mutation>", "a.B\n", "a.B")
        val ofTwoShards = run(mode = "merge", third = "2")

        val ofOneShard = run(mode = "merge", third = "1")

        assertThat(ofTwoShards).isEqualTo(1)
        assertThat(ofOneShard).isZero()
        assertThat(Files.readAllLines(reports.resolve("detekt.xml")))
            .contains("<mutation status='KILLED'>a</mutation>")
        assertThat(reports.resolve("commit")).hasContent(COMMIT)
    }

    @Test
    fun `refuses to merge the reports of a missing shard or of shards of different commits`() {
        val none = run(mode = "merge", third = "1")
        part("pit-part-cli-1", "<mutation>a</mutation>", "", "a.B")
        val missing = run(mode = "merge", third = "2")
        part("pit-part-cli-2", "<mutation>b</mutation>", "", "a.C", commit = "fedcba9876543210fedcba9876543210fedcba98")

        val different = run(mode = "merge", third = "2")

        assertThat(listOf(none, missing, different)).containsOnly(1)
        assertThat(reports).doesNotExist()
    }

    @Test
    fun `refuses to merge the reports of shards that split by different reports or ran a class twice`() {
        part("pit-part-cli-1", "<mutation>a</mutation>", "", "a.B")
        part("pit-part-cli-2", "<mutation>b</mutation>", "", "a.C", key = "pit-report-cli-lang-0-2")
        val keys = run(mode = "merge", third = "2")
        part("pit-part-cli-2", "<mutation>b</mutation>", "", "a.C,a.B")

        val twice = run(mode = "merge", third = "2")
        part("pit-part-cli-2", "<mutation>b</mutation>", "", "a.C")

        assertThat(listOf(keys, twice)).containsOnly(1)
        assertThat(reports).doesNotExist()
        assertThat(run(mode = "merge", third = "2")).isZero()
    }

    @Test
    fun `records the reads of the tests of each subproject, which a merge adds to the report of the job`() {
        val exit = run(mode = "reads")
        part("pit-part-cli-1", "<mutation status='KILLED'>a</mutation>", "", "a.B")
        val merged = run(mode = "merge", third = "1")

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(listOf(":cli:shadowJar") + TRACE_BOTH)
        assertThat(Files.readAllLines(calls)).contains("detekt/build/test-reads", "models/build/test-reads")
        assertThat(checkout.resolve("build/pit-reads/detekt.reads")).hasContent("none")
        assertThat(merged).isZero()
        assertThat(reports.resolve("models.reads")).hasContent("none")
    }

    @Test
    fun `passes the record of the reads to the choice when the settings of mise toml stay`() {
        reportOfFullRun(MISE, reads = true)
        Files.writeString(checkout.resolve("mise.toml"), MISE.replace("2026-12_rev3", "2026-12_rev4"))

        val exit = run(shard = "2/3")

        assertThat(exit).isZero()
        assertThat(
            valuesOf("--reads")
        ).containsExactly("build/pit-reports/detekt.reads", "build/pit-reports/models.reads")
        assertThat(valuesOf("--shard")).containsExactly("2/3", "2/3")
        assertThat(valuesOf("--tests-file")).hasSize(2)
    }

    @Test
    fun `runs PIT over the chosen classes with the chosen test classes, or with every test without them`() {
        reportOfFullRun(MISE, reads = true)
        Files.writeString(checkout.resolve("mise.toml"), MISE)

        val chosen = run(printed = "a.B", tests = "a.BTest,a.CTest")
        val every = run(printed = "a.B")

        assertThat(chosen).isZero()
        assertThat(every).isZero()
        assertThat(arguments().filter { it.first().endsWith(":pitest") }).containsExactly(
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.B", "-PpitTests=a.BTest,a.CTest"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.B", "-PpitTests=a.BTest,a.CTest"),
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.B"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.B")
        )
    }

    @Test
    fun `runs PIT locally over the given classes with the test classes that load them in a new record`() {
        Files.writeString(checkout.resolve("mise.toml"), MISE)

        val exit = run(mode = "local", printed = "a.BTest", third = "a.B*")

        assertThat(exit).isZero()
        assertThat(arguments()).containsExactly(
            listOf(":cli:shadowJar") + TRACE_BOTH,
            listOf(":detekt:pitest", "--rerun", "-PpitTargets=a.B*", "-PpitTests=a.BTest"),
            listOf(":models:pitest", "--rerun", "-PpitTargets=a.B*", "-PpitTests=a.BTest")
        )
        assertThat(Files.readAllLines(calls).filter { it == "--list-tests" }).hasSize(2)
        assertThat(checkout.resolve("build/pit-local/detekt.reads")).hasContent("a.BTest")
        assertThat(run(mode = "local", printed = "", third = "a.B*")).isZero()
        assertThat(arguments().last()).containsExactly(":models:pitest", "--rerun", "-PpitTargets=a.B*")
    }

    @Test
    fun `leaves out the record of the reads after a change of the settings of mise toml or without a record`() {
        reportOfFullRun(MISE, reads = true)
        Files.writeString(checkout.resolve("mise.toml"), MISE.replace("1.7.4", "1.8.0"))
        run()
        Files.writeString(checkout.resolve("mise.toml"), MISE)
        listOf("detekt", "models").forEach { Files.delete(reports.resolve("$it.reads")) }
        run()

        assertThat(valuesOf("--reads")).isEmpty()
        assertThat(ignoredFiles()).hasSize(4)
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
        const val KEY = "pit-report-cli-lang-0-1"
        val RERUN_BOTH = listOf(":detekt:pitest", "--rerun", ":models:pitest", "--rerun")
        val TRACE_BOTH = listOf(":detekt:testReads", ":models:testReads")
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
