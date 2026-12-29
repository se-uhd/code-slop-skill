package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.PUSH_CHECK_SECONDS
import de.seuhd.codeslop.cli.support.Running
import de.seuhd.codeslop.cli.support.begin
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.sha256
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/** The command lines of the review commands, with the lines that Git passes to the `pre-push` hook for `check-push`. */
@Timeout(value = PUSH_CHECK_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ReviewCommandsTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }

    private fun run(
        vararg args: String,
        input: String = "",
        env: Map<String, String> = emptyMap()
    ): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val terminal =
            Terminal(PrintStream(out), PrintStream(err), reviews.root, ByteArrayInputStream(input.toByteArray()))
        val code =
            if (args.first() == "check-push") {
                PushCheckCommands.checkPush(terminal, args.drop(1), env = env)
            } else {
                ReviewCommands.COMMANDS.single { it.name == args.first() }.run(terminal, args.drop(1))
            }
        return Triple(code, out.toString().trim(), err.toString())
    }

    private fun together(vararg runs: List<String>): List<Triple<Int, String, String>> {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val classPath = System.getProperty("java.class.path")
        val started = runs.map { args -> ProcessBuilder(listOf(java, "-cp", classPath, MAIN) + args).begin() }
        try {
            return started.map { it.finish(TIMEOUT) }.map { Triple(it.code, it.output.trim(), it.error) }
        } finally {
            started.forEach(Running::close)
        }
    }

    @Test
    fun `both commands for the working tree end with exit code 2 when Git cannot read a file of it`() {
        val base = reviews.head()
        val closed = reviews.repository.write("src/closed.sh", "echo\n")
        Files.setPosixFilePermissions(closed, emptySet())
        val range = listOf("--root", reviews.root.toString(), "--base", base, "--head", "worktree")
        val report = reviews.report("full", "I1 major src/app.sh:1 open")
        val write = listOf("write-review-record", "--type", "full", "--report", report)

        val runs =
            listOf(listOf("show-review-plan"), write).map { command ->
                val err = ByteArrayOutputStream()
                val terminal =
                    Terminal(
                        PrintStream(ByteArrayOutputStream()),
                        PrintStream(err),
                        reviews.root,
                        InputStream.nullInputStream()
                    )
                Cli(terminal).run(command + range) to OutputRows.kinds(err.toString())
            }

        assertThat(runs).containsOnly(CheckResult.EXIT_FAILURE to listOf("internal-error"))
        assertThat(RecordStore(Trees(reviews.root)).all().first).isEmpty()
    }

    @Test
    fun `write-review-record keeps both records of two processes at once, also of two follow-ups of one record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo $((1 / 0))\n")
        val fix = reviews.commit("src/app.sh", "echo 1\n")
        val write = listOf("write-review-record", "--root", reviews.root.toString(), "--report")
        val open = reviews.planned(reviews.report("open", "I1 major src/app.sh:1 open"), base, head)
        val full = write + listOf(open, "--base", base, "--head", head, "--type", "full")
        val closed = reviews.planned(reviews.report("closed", "I1 major src/app.sh:1 closed"), head, fix)
        val followUp = { id: String ->
            write + listOf(closed, "--base", head, "--head", fix, "--type", "follow-up", "--previous", id)
        }

        val records = (1..TRIALS).flatMap { together(full, full) }
        val ids = records.map { it.second.removePrefix("[record-id] ") }
        val followUps = ids.take(TRIALS).flatMap { together(followUp(it), followUp(it)) }

        assertThat((records + followUps).map { it.first }).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(ids + followUps.map { it.second.removePrefix("[record-id] ") })
            .doesNotHaveDuplicates()
            .hasSize(4 * TRIALS)
        assertThat(RecordStore(Trees(reviews.root)).all().let { [valid, invalid] -> valid.size to invalid.size })
            .isEqualTo(4 * TRIALS to 0)
    }

    @Test
    fun `prints the ID of a new record, and the check of the range passes once a follow-up accepts its finding`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.planned(reviews.report("full", "I1 minor src/app.sh:1 open"), base, head)

        val unchecked = run("check-push", "$base..$head")
        val plan = run("show-review-plan", "--base", base, "--head", head)
        val [code, printed, _] =
            run(
                "write-review-record",
                "--report",
                report,
                "--base",
                base,
                "--head",
                head,
                "--type",
                "full"
            )
        val id = printed.removePrefix("[record-id] ")
        val open = run("check-push", "$base..$head")
        val accepted = reviews.planned(reviews.report("accepted", "I1 minor src/app.sh:1 accepted"), head, head)
        val followUp =
            run(
                "write-review-record",
                "--report",
                accepted,
                "--base",
                head,
                "--head",
                head,
                "--type",
                "follow-up",
                "--previous",
                id
            )
        val closed = run("check-push", "$base..$head")

        assertThat(plan.second.lines()).contains("target: ${reviews.tree(base)}..$head", "lines: 2", "type: short")
        assertThat(categories(plan.second.lines())).containsExactly(
            "functional-correctness",
            "security",
            "robustness",
            "maintainability",
            "architecture",
            "documentation",
            "root-cause",
            "tests"
        )
        assertThat(unchecked.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(
            OutputRows.placesAndKinds(unchecked.third)
        ).containsExactly("$base..$head" to "commit-without-review-record")
        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(printed)).containsExactly(null to "record-id")
        assertThat(id).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
        assertThat(OutputRows.placesAndKinds(open.third)).containsExactly("$base..$head" to "open-issue")
        assertThat(open.third).contains("I1")
        assertThat(followUp.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(closed.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(closed.second)).containsExactly("$base..$head" to "reviewed-push")
    }

    private fun record(
        report: String,
        base: String,
        head: String,
        type: String,
        previous: String? = null
    ): Triple<Int, String, String> {
        val option = previous?.let { listOf("--previous", it) }.orEmpty()
        val planned = reviews.planned(report, base, head)
        val args = listOf("--report", planned, "--base", base, "--head", head, "--type", type) + option
        val result = run("write-review-record", *args.toTypedArray())
        return Triple(result.first, result.second.removePrefix("[record-id] "), result.third)
    }

    @Test
    fun `a follow-up and a full review with --previous close a finding beside a change of another file`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val [_, full] = record(reviews.report("full", "I1 major src/app.sh:1 open"), base, head, "full")
        reviews.repository.write("src/app.sh", "echo fixed\n")
        val fix = reviews.commit("src/other.sh", "echo other\n")
        val closed = reviews.report("closed", "I1 major src/app.sh:1 closed")

        val followUp = record(closed, head, fix, "follow-up", full)
        val carried = record(closed, head, fix, "full", full)
        val defect = run("check-push", "$base..$head")
        val passed = run("check-push", "$base..$fix")
        val back = reviews.commit("src/app.sh", "echo two\n")
        val reopened = record(reviews.report("open", "I1 major src/app.sh:1 open"), fix, back, "full", carried.second)
        val refused = run("check-push", "$base..$back")

        assertThat(listOf(followUp.first, carried.first, reopened.first)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(defect.third)).containsExactly("$base..$head" to "open-issue")
        assertThat(OutputRows.placesAndKinds(passed.second)).containsOnly("$base..$fix" to "reviewed-push")
        assertThat(passed.second).contains(RecordStore.short(followUp.second), "(follow-up)")
        assertThat(passed.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(refused.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(refused.third)).contains("$base..$back" to "open-issue")
        assertThat(refused.third.lines()).anyMatch { "[open-issue]" in it && "I1" in it && reopened.second in it }
    }

    @Test
    fun `a full review with --previous needs the status of each finding and must start at the head of the record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val [_, full] = record(reviews.report("full", "I1 major src/app.sh:1 open"), base, head, "full")
        val fix = reviews.commit("src/app.sh", "echo fixed\n")
        val closed = reviews.report("closed", "I1 major src/app.sh:1 closed")

        val silent = record(reviews.report("silent", "I2 minor src/app.sh:1 open"), head, fix, "full", full)
        val early = record(closed, base, fix, "full", full)

        assertThat(listOf(silent, early)).allSatisfy {
            assertThat(it.first).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(it.second).isEmpty()
        }
        assertThat(OutputRows.kinds(silent.third)).containsExactly("issue-without-status")
        assertThat(OutputRows.placesAndKinds(early.third)).containsExactly(full to "previous-record-of-another-tree")
    }

    @Test
    fun `exits with 2 for --previous of a short review or an unknown record, and for a follow-up without it`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "I1 minor src/app.sh:1 open")
        val [_, full] = record(report, base, head, "full")
        val fix = reviews.commit("src/app.sh", "echo three\n")

        val short = record(report, head, fix, "short", full)
        val followUp = record(report, head, fix, "follow-up")
        val unknown = record(report, head, fix, "full", "0".repeat(40))

        assertThat(listOf(short, followUp, unknown)).allSatisfy {
            assertThat(it.first).isEqualTo(CheckResult.EXIT_FAILURE)
            assertThat(it.second).isEmpty()
        }
        assertThat(OutputRows.kinds(short.third + followUp.third + unknown.third)).containsExactly(
            "short-review-with-previous-record",
            "follow-up-without-previous-record",
            "unusable-previous-record"
        )
    }

    @Test
    fun `write-review-record and show-review-plan exit with 2 on a base that is no commit, and name it on stderr`() {
        val head = reviews.head()
        val report = reviews.report("full", "I1 minor src/app.sh:1 open")
        val missing = "0".repeat(40)

        val record =
            run("write-review-record", "--report", report, "--base", missing, "--head", head, "--type", "full")
        val plan = run("show-review-plan", "--base", missing, "--head", head)

        assertThat(listOf(record.first, plan.first)).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(listOf(record.second, plan.second)).containsOnly("")
        assertThat(listOf(record.third, plan.third)).allSatisfy {
            assertThat(OutputRows.kinds(it)).containsExactly("unknown-commit")
            assertThat(it).contains(missing)
        }
    }

    @Test
    fun `check-push exits with 2 on a range whose base is no commit, and names the range on stderr`() {
        val range = "${"0".repeat(40)}..${reviews.head()}"

        val checked = run("check-push", range)

        assertThat(checked.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(checked.second).isEmpty()
        assertThat(OutputRows.placesAndKinds(checked.third)).containsExactly(null to "invalid-commit-range")
        assertThat(checked.third).contains(range)
    }

    @Test
    fun `check-push passes a range with a note on stdout when the configuration of its base does not set required`() {
        val unset = reviews.commit("code-slop.toml", "[review]\nshort-lines = 50\n")
        val off = reviews.commit("code-slop.toml", "[review]\nrequired = false\n")
        val head = reviews.commit("src/app.sh", "echo two\n")

        val noted = run("check-push", "$unset..$head")
        val silent = run("check-push", "$off..$head")

        assertThat(listOf(noted.first, silent.first)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(noted.second)).containsExactly(null to "missing-setting")
        assertThat(listOf(noted.third, silent.second, silent.third)).containsOnly("")
    }

    @Test
    fun `show-review-plan plans a follow-up or a full review after the record of --previous, and needs that record`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val id = checkNotNull(reviews.record(base, head).id)
        val fix = reviews.commit("src/app.sh", "echo three\n")
        val large = reviews.commit("src/lib.sh", (1..100).joinToString("") { "echo $it\n" })

        val small = run("show-review-plan", "--base", head, "--head", fix, "--previous", id)
        val full = run("show-review-plan", "--base", head, "--head", large, "--previous", id)
        val unknown = run("show-review-plan", "--base", head, "--head", fix, "--previous", "0".repeat(12))

        assertThat(listOf(small.first, full.first)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(small.second.lines()).contains("lines: 2", "type: follow-up")
        assertThat(full.second.lines()).contains("lines: 102", "type: full")
        assertThat(unknown.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(unknown.second).isEmpty()
        assertThat(OutputRows.kinds(unknown.third)).containsExactly("unusable-previous-record")
    }

    private fun pin(
        checksum: String,
        version: String = "2027-01"
    ) = reviews.commit(
        "mise.toml",
        "[tools]\n\"http:code-slop-cli\" = { version = \"$version\", checksum = \"sha256:$checksum\" }\n"
    )

    private fun installed(version: String = "2027-01"): Path {
        val jar = work.resolve("mise/installs/http-code-slop-cli/$version/code-slop-cli-$version.jar")
        Files.createDirectories(jar.parent)
        JarOutputStream(Files.newOutputStream(jar), manifestOfTheseClasses()).close()
        return jar
    }

    @Test
    fun `runs the jar that the commit of the remote pins, and fails when that jar is missing`() {
        val bare = reviews.remote()
        val head = pin(sha256(installed()))
        reviews.repository.git("push", "-q", "origin", "main")
        val next = reviews.commit("src/app.sh", "echo two\n")
        val line = "refs/heads/main $next refs/heads/main $head\n"
        val env = mapOf("MISE_DATA_DIR" to work.resolve("mise").toString())

        val refused = run("check-push", "origin", bare.toString(), input = line, env = env)
        val missing = run("check-push", "origin", bare.toString(), input = line)
        reviews.record(head, next)
        val passed = run("check-push", "origin", bare.toString(), input = line, env = env)

        assertThat(refused.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(passed.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(listOf(refused, passed).map { OutputRows.kinds(it.third) })
            .containsOnly(listOf("delegated-check"))
        assertThat(missing.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.kinds(missing.third)).containsExactly("missing-pinned-jar")
        assertThat(missing.third).contains("2027-01")
    }

    @Test
    fun `runs the jar of an old release that the remote pins, as for any other release`() {
        val bare = reviews.remote()
        val old = pin(sha256(installed("2026-12_rev2")), "2026-12_rev2")
        reviews.repository.git("push", "-q", "origin", "main")
        pin("1".repeat(64), "2026-12_rev3")
        val next = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(old, next)
        val line = "refs/heads/main $next refs/heads/main $old\n"
        val env = mapOf("MISE_DATA_DIR" to work.resolve("mise").toString())

        val push = run("check-push", "origin", bare.toString(), input = line, env = env)

        assertThat(push.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(push.second).isEmpty()
        assertThat(OutputRows.kinds(push.third)).containsExactly("delegated-check")
    }

    @Test
    fun `takes the jar that the configuration of each ref pins, not the one of the first ref`() {
        val bare = reviews.remote()
        val current = pin("0".repeat(64), BuildVersion.CURRENT)
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.git("switch", "-q", "-c", "release")
        val pinned = pin("1".repeat(64))
        reviews.repository.git("push", "-q", "origin", "release")
        val next = reviews.commit("src/app.sh", "echo two\n")
        val lines =
            "refs/heads/main $next refs/heads/main $current\nrefs/heads/release $next refs/heads/release $pinned\n"
        val env = mapOf("MISE_DATA_DIR" to work.resolve("mise").toString())

        val push = run("check-push", "origin", bare.toString(), input = lines, env = env)

        assertThat(push.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(push.third.lines().filter { "refs/heads/" in it || "2027-01" in it })
            .anyMatch { it.startsWith("refs/heads/main:") && next.take(12) in it }
            .anyMatch { "2027-01" in it }
            .noneMatch { it.startsWith("refs/heads/release:") }
    }

    private fun manifestOfTheseClasses(): Manifest =
        Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes[Attributes.Name.MAIN_CLASS] = "de.seuhd.codeslop.cli.MainKt"
            mainAttributes[Attributes.Name.CLASS_PATH] =
                System
                    .getProperty(
                        "java.class.path"
                    ).split(File.pathSeparator)
                    .joinToString(" ") { File(it).toURI().toString() }
        }

    @Test
    fun `reads the refs of a push on stdin, and refuses arguments that name neither a remote nor a range`() {
        val bare = reviews.remote()
        val head = reviews.head()

        val push =
            run(
                "check-push",
                "origin",
                bare.toString(),
                input = "refs/heads/main $head refs/heads/main ${"0".repeat(40)}\n"
            )

        assertThat(push.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(
            OutputRows.placesAndKinds(push.third)
        ).containsExactly("refs/heads/main" to "commit-without-review-record")
        assertThat(push.third).contains(head.take(12))
        val empty = run("check-push", "origin", bare.toString(), input = "")
        assertThat(empty.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.kinds(empty.third)).containsExactly("push-without-refs")
        assertThatThrownBy { run("check-push", "main") }.isInstanceOf(UsageException::class.java)
        assertThatThrownBy { run("check-push", "origin", bare.toString(), "main") }
            .isInstanceOf(UsageException::class.java)
        assertThatThrownBy {
            run(
                "write-review-record",
                "--report",
                "r.md",
                "--base",
                head,
                "--head",
                head
            )
        }.isInstanceOf(UsageException::class.java)
    }

    private companion object {
        const val MAIN = "de.seuhd.codeslop.cli.MainKt"
        const val TIMEOUT = 60L
        const val TRIALS = 2
    }
}
