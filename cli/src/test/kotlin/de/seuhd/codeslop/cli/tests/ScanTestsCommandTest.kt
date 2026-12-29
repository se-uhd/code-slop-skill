package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class ScanTestsCommandTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val path = "src/test/kotlin/ATest.kt"
    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun run(vararg args: String): Int = run(Config.EMPTY, *args)

    private fun run(
        config: Config,
        vararg args: String
    ): Int {
        val command = ScanTestsCommand(repository.root, config, PrintStream(out), PrintStream(err))
        val baseline = BaselineCommands(repository.root, config, PrintStream(out), PrintStream(err))
        val rest = args.drop(1)
        return when (args.firstOrNull()) {
            "update-baseline" -> baseline.updateBaseline()
            "check-baseline" -> baseline.checkBaseline(rest.single())
            "--list" -> command.list(rest)
            "--warnings" -> command.scan(rest, warnings = true)
            else -> command.scan(args.toList(), warnings = false)
        }
    }

    private fun baselineAt(path: String) = Config(mapOf("tests" to mapOf("baseline" to path)))

    @Test
    fun `lists the test files among the given files`() {
        repository.write(path, "fun a() {\n}\n")
        repository.write("src/main/kotlin/A.kt", "fun a() {\n}\n")

        val exit = run("--list", path, "src/main/kotlin/A.kt", "README.md")

        assertThat(exit).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(out.toString())).containsExactly(null to "test-file")
        assertThat(out.toString().trim()).endsWith(" $path")
    }

    @Test
    fun `lists a file that a test loads as a support file`() {
        repository.write(
            "tests/order.bats",
            $$"load helper\n\n@test \"a\" {\n  run total\n  [ \"$status\" -eq 0 ]\n}\n"
        )
        repository.write("tests/helper.bash", "total() {\n  echo 3\n}\n")
        repository.commit()

        val exit = run("--list")

        assertThat(exit).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString().lines().filter { it.isNotBlank() })
            .containsExactly("[test-file] tests/order.bats", "[support-file] tests/helper.bash")
    }

    @Test
    fun `lists the data files of the production code among the given files, and compares a test with their values`() {
        val test = "tests/products.bats"
        repository.write("mac/agent.sh", $$"#!/bin/bash\nPRODUCTS_FILE=\"$REPO_DIR/mac/products.tsv\"\n")
        repository.write("mac/products.tsv", "postgres\t--version\tthe database server of the agent\n")
        repository.write("docs/messages.json", "{\"sent\": \"The message of the agent is on its way\"}\n")
        repository.write(
            test,
            $$"@test \"a\" {\n  run mac/agent.sh\n  [ \"$output\" = \"the database server of the agent\" ]\n" +
                $$"  [ \"$output\" = \"The message of the agent is on its way\" ]\n}\n"
        )
        repository.commit()
        val config = Config(mapOf("tests" to mapOf("data" to listOf("docs/messages.json"))))

        val listed = run(config, "--list")
        val all = out.toString().lines().filter { it.isNotBlank() }
        out.reset()
        run(config, "--list", "mac", test)
        val named = out.toString().lines().filter { it.isNotBlank() }
        val plain = run(test)
        val configured = run(config, test)

        assertThat(listed).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(all).containsExactly(
            "[test-file] $test",
            "[data-file] docs/messages.json",
            "[data-file] mac/products.tsv"
        )
        assertThat(named).containsExactly("[test-file] $test", "[data-file] mac/products.tsv")
        assertThat(plain).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(configured).isEqualTo(CheckResult.EXIT_ISSUES)
        val lines = err.toString().lines().filter { "[fragile-test]" in it }
        assertThat(lines.map { it.substringBefore(" [") }).containsExactly("$test:3:", "$test:3:", "$test:4:")
    }

    private fun sleeps(count: Int) = "fun a() {\n" + "    Thread.sleep(1)\n".repeat(count) + "}\n"

    private fun baseline() =
        Files.readString(repository.root.resolve(Baseline.DEFAULT_PATH)).lines().drop(1).filter {
            it.isNotBlank()
        }

    @Test
    fun `scans every test file of a full scan, also one with a name that Git quotes`() {
        val quoted = listOf("src/test/kotlin/ÄpfelTest.kt", "src/test/kotlin/Quote\"Test.kt")
        quoted.forEach { repository.write(it, sleeps(1)) }
        repository.commit()

        assertThat(run()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[0]}:2: [fixed-wait]") }
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[1]}:2: [fixed-wait]") }
    }

    @Test
    fun `writes a missing baseline and lowers it but never raises it`() {
        repository.write(path, sleeps(2))

        val created = run("update-baseline")
        val createdOut = out.toString()
        val createdBaseline = baseline()
        repository.write(path, sleeps(1))
        out.reset()
        val lowered = run("update-baseline")
        val loweredOut = out.toString()
        val loweredBaseline = baseline()
        repository.write(path, sleeps(3))
        err.reset()
        val raised = run("update-baseline")

        assertThat(listOf(created, lowered, raised))
            .containsExactly(CheckResult.EXIT_CLEAN, CheckResult.EXIT_CLEAN, CheckResult.EXIT_ISSUES)
        assertThat(createdBaseline).containsExactly("fixed-wait,$path,2")
        assertThat(loweredBaseline).containsExactly("fixed-wait,$path,1")
        assertThat(baseline()).containsExactly("fixed-wait,$path,1")
        assertThat(listOf(createdOut, loweredOut).map { OutputRows.placesAndKinds(it) }).containsExactly(
            listOf(Baseline.DEFAULT_PATH to "written-baseline"),
            listOf(Baseline.DEFAULT_PATH to "updated-baseline")
        )
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly(path to BaselineGuard.RAISED, null to "advice")
    }

    @Test
    fun `fails to write or to update the baseline with each test file that the scan cannot read`() {
        val unread = "src/test/kotlin/UnreadTest.kt"
        repository.write(path, sleeps(2))
        repository.write(unread, sleeps(1))
        repository.commit()
        run("update-baseline")
        val before = baseline()
        Files.delete(repository.root.resolve(unread))
        Files.createDirectory(repository.root.resolve(unread))
        err.reset()

        val updated = run("update-baseline")
        val updateErr = err.toString()
        val kept = baseline()
        Files.delete(repository.root.resolve(Baseline.DEFAULT_PATH))
        err.reset()
        val created = run("update-baseline")
        val createErr = err.toString()

        assertThat(before).containsExactlyInAnyOrder("fixed-wait,$path,2", "fixed-wait,$unread,1")
        assertThat(kept).isEqualTo(before)
        assertThat(listOf(updated, created)).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(listOf(updateErr, createErr)).allSatisfy {
            assertThat(OutputRows.placesAndKinds(it)).containsExactly(unread to "unreadable-test-file")
        }
        assertThat(Files.exists(repository.root.resolve(Baseline.DEFAULT_PATH))).isFalse()
    }

    @Test
    fun `fails when the baseline allows more than in the base revision`() {
        repository.write(path, sleeps(1))
        run("update-baseline")
        repository.commit()
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,2\n")

        assertThat(run("check-baseline", "HEAD")).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly(Baseline.DEFAULT_PATH to BaselineGuard.RAISED)
        assertThat(err.toString()).contains(path)
    }

    @Test
    fun `passes the first baseline against a revision without code-slop, and names a revision without a baseline`() {
        repository.write(path, sleeps(1))
        repository.commit()
        val before = repository.git("rev-parse", "HEAD").trim()
        repository.write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.csv\"\n")
        repository.commit()
        repository.write("ci/baseline.csv", "rule,file,count\nfixed-wait,$path,1\n")
        val config = Config.load(repository.root)

        val adoption = run(config, "check-baseline", before)
        val adopted = run(config, "check-baseline", "HEAD")

        assertThat(listOf(adoption, adopted)).containsExactly(CheckResult.EXIT_CLEAN, CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(out.toString()))
            .containsExactly(before to "adoption-of-code-slop", "HEAD" to "setup-without-baseline")
        assertThat(out.toString()).contains("ci/baseline.csv")
    }

    @Test
    fun `fails a configuration removed and added again with a higher baseline against the base before both`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,1\n")
        repository.commit()
        val base = repository.git("rev-parse", "HEAD").trim()
        repository.git("rm", "-q", "code-slop.toml", Baseline.DEFAULT_PATH)
        repository.commit()
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,2\n")
        val config = Config.load(repository.root)

        assertThat(run(config, "check-baseline", "HEAD")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(run(config, "check-baseline", base)).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly(Baseline.DEFAULT_PATH to BaselineGuard.RAISED)
        assertThat(err.toString().words()).containsSubsequence("2", "fixed-wait", path, base, "1")
    }

    @Test
    fun `fails when the configuration checks less than in the base revision, and passes the same one`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        val off = Config(mapOf("rules" to mapOf("flaky-test" to mapOf("enabled" to false))))

        val same = run(Config.load(repository.root), "check-baseline", "HEAD")
        val loosened = run(off, "check-baseline", "HEAD")

        assertThat(same).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(loosened).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsOnly("code-slop.toml" to Loosening.LOOSENED)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .allSatisfy { assertThat(it).contains("HEAD") }
            .satisfiesExactlyInAnyOrder(
                { assertThat(it).contains("flaky-test") },
                { assertThat(it).contains("[suppressions] after") }
            )
    }

    @Test
    fun `names a line of the baseline that is no entry, and refuses to update the baseline`() {
        repository.write(path, sleeps(1))
        run("update-baseline")
        val file = repository.root.resolve(Baseline.DEFAULT_PATH)
        Files.writeString(file, Files.readString(file).replace("fixed-wait,$path,1", "fixed-wait $path 1"))
        repository.commit()
        err.reset()

        val scan = run()
        val update = run("update-baseline")
        val check = run("check-baseline", "HEAD")

        assertThat(listOf(scan, update, check))
            .containsExactly(CheckResult.EXIT_ISSUES, CheckResult.EXIT_FAILURE, CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()).filter { it.second == "malformed-baseline" })
            .containsOnly("${Baseline.DEFAULT_PATH}:2" to "malformed-baseline")
            .hasSize(3)
        assertThat(Files.readString(repository.root.resolve(Baseline.DEFAULT_PATH))).contains("fixed-wait $path 1")
    }

    @Test
    fun `fails on an error that the baseline does not allow`() {
        repository.write(path, sleeps(2))
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,1\n")

        assertThat(run()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("$path:2" to "fixed-wait", "$path:3" to "fixed-wait")
    }

    @Test
    fun `refuses a baseline outside the repository and leaves the file as it is`() {
        repository.write(path, "class ATest\n")
        val notes = Files.writeString(work.resolve("notes.txt"), "my notes\n")

        val codes =
            listOf(listOf("update-baseline"), listOf("check-baseline", "HEAD")).map {
                run(baselineAt("../notes.txt"), *it.toTypedArray())
            }
        val refusals = err.toString().lines().filter { it.isNotBlank() }
        err.reset()
        val scan = run(baselineAt("../notes.txt"))

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(refusals).hasSize(2).allSatisfy { assertThat(it).contains("../notes.txt") }
        assertThat(OutputRows.kinds(refusals.joinToString("\n"))).containsOnly("unsafe-path")
        assertThat(scan).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.kinds(err.toString())).containsExactly("unsafe-path")
        assertThat(err.toString()).contains("../notes.txt")
        assertThat(Files.readString(notes)).isEqualTo("my notes\n")
    }

    @Test
    fun `updates only a file that is a baseline`() {
        repository.write(path, "class ATest\n")
        repository.write("README.md", "# Readme\n")

        val code = run(baselineAt("README.md"), "update-baseline")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly("README.md" to "foreign-baseline")
        assertThat(Files.readString(repository.root.resolve("README.md"))).isEqualTo("# Readme\n")
    }

    @Test
    fun `prints the errors, and the warnings only on request`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n    val now = Instant.now()\n}\n")

        val plain = run()
        val printed = out.toString()
        run("--warnings")

        assertThat(plain).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsOnly("$path:2" to "fixed-wait")
        assertThat(printed).doesNotContain("[flaky-test]")
        assertThat(out.toString()).contains("$path:3: [flaky-test]")
    }

    @Test
    fun `names the baseline when it tolerates errors`() {
        repository.write(path, sleeps(1))
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,1\n")

        assertThat(run()).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(out.toString()))
            .containsExactly(Baseline.DEFAULT_PATH to "tolerated-error-count")
    }

    @Test
    fun `passes with a note on a shell file that shfmt cannot parse`() {
        repository.write("tests/a.bats", "@test \"a\" {\n  echo \"open\n}\n")

        assertThat(run()).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(out.toString())).containsExactly("tests/a.bats" to "unread-shell-file")
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `fails on a baseline entry that allows more errors than a shell file has`() {
        repository.write("tests/a.bats", "@test \"a\" {\n  [ -f a ]\n}\n")
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nflaky-test,tests/a.bats,1\n")

        assertThat(run()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly(Baseline.DEFAULT_PATH to "stale-baseline-entry")
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        assertThat(run("src/test/kotlin/Missing.kt")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("src/test/kotlin/Missing.kt" to "unreadable-test-file")
    }

    @Test
    fun `fails on each given path that does not exist, and scans the other files`() {
        repository.write(path, sleeps(1))
        repository.write("README.md", "x\n")
        Files.createSymbolicLink(repository.root.resolve("notes.md"), repository.root.resolve("gone.md"))

        val missing = run("no/such.py", "README.md", "no/folder")
        val missingRows = OutputRows.placesAndKinds(err.toString())
        val missingOutput = out.toString()
        err.reset()
        val both = run("no/such.py", path)
        val bothRows = OutputRows.placesAndKinds(err.toString())
        err.reset()
        val link = run("notes.md")

        assertThat(missing).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(missingRows).containsExactly("no/such.py" to "missing-file", "no/folder" to "missing-file")
        assertThat(missingOutput).isEmpty()
        assertThat(both).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(bothRows).containsExactly("$path:2" to "fixed-wait", "no/such.py" to "missing-file")
        assertThat(link).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `lists a deleted test file among the given files, as a diff names it`() {
        assertThat(run("--list", path, "no/such.py")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString().trim().lines()).containsExactly("[test-file] $path")
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `notes once that the given files hold no test, and nothing beside a test or a support file`() {
        repository.write("README.md", "x\n")
        repository.write("tests.py", "def test_a():\n    assert total() == 3\n")
        repository.write(path, "fun a() {\n}\n")
        repository.write("tests/stubs/curl", "#!/bin/sh\necho ok\n")
        repository.write("tests/a.bats", "load helper\n@test \"a\" {\n  check_a\n}\n")
        repository.write("tests/helper.bash", "check_a() {\n  [ -f a ]\n}\n")

        val exit = run("README.md", "tests.py")
        val rows = OutputRows.placesAndKinds(out.toString())
        out.reset()
        val read =
            listOf(path, "tests/stubs/curl", "tests/helper.bash").map { run("README.md", it) }

        assertThat(exit).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(rows).containsExactly(null to "no-test-file")
        assertThat(read).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `takes an absolute path inside the root as a relative one`() {
        repository.write(path, sleeps(1))

        assertThat(run(repository.root.resolve(path).toString())).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly("$path:2" to "fixed-wait")
    }

    @Test
    fun `takes an absolute path through a symbolic link to the root as a relative one, with its baseline`() {
        repository.write(path, sleeps(1))
        run("update-baseline")
        val link = Files.createSymbolicLink(work.resolve("link"), repository.root)
        val missing = link.resolve("src/test/kotlin/Missing.kt").toString()

        val exit = run(link.resolve(path).toString(), missing)

        assertThat(exit).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("src/test/kotlin/Missing.kt" to "unreadable-test-file")
        assertThat(OutputRows.placesAndKinds(out.toString()))
            .endsWith(Baseline.DEFAULT_PATH to "tolerated-error-count")
        assertThat(
            out
                .toString()
                .trim()
                .lines()
                .last()
        ).contains(" 1 ")
    }

    @Test
    fun `drops the baseline entry of a file without errors and names a file whose count rose`() {
        val other = "src/test/kotlin/BTest.kt"
        repository.write(path, sleeps(1))
        repository.write(other, sleeps(1))
        run("update-baseline")
        repository.write(path, sleeps(0))

        val lowered = run("update-baseline")
        val loweredBaseline = baseline()
        repository.write(path, sleeps(1))
        val raised = run("update-baseline")

        assertThat(lowered).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(loweredBaseline).containsExactly("fixed-wait,$other,1")
        assertThat(raised).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            path to BaselineGuard.RAISED,
            null to "advice"
        )
    }

    @Test
    fun `passes when the base revision allows as much`() {
        repository.write(path, sleeps(1))
        run("update-baseline")
        repository.commit()

        out.reset()
        val same = run("check-baseline", "HEAD")

        assertThat(same).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(Baseline.read(repository.root.resolve(Baseline.DEFAULT_PATH)).counts).hasSize(1)
        assertThat(err.toString()).isEmpty()
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `shows the suppression comment in the comment form of the repository`() {
        repository.write(path, sleeps(1))
        repository.write("tests/a.bats", "@test \"a\" {\n  sleep 1\n}\n")
        val after = Config(mapOf("suppressions" to mapOf("after" to listOf("ADR-\\d{3} "))))

        run()
        val plain = out.toString()
        out.reset()
        run(after)

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(
            plain
        ).contains("# code-slop: allow fixed-wait <reason>", "// code-slop: allow fixed-wait <reason>")
        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment after a pattern
        assertThat(out.toString()).contains("// ADR-NNN code-slop: allow fixed-wait <reason>")
    }

    @Test
    fun `fails when the revision of the baseline guard is missing`() {
        repository.write(path, sleeps(1))
        run("update-baseline")
        repository.commit()

        assertThat(run("check-baseline", "origin/main")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly("origin/main" to "unknown-commit")
    }

    @Test
    fun `compares a moved baseline with the baseline of the revision at its old path`() {
        repository.write(path, sleeps(2))
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$path,1\n")
        repository.commit()
        repository.write("config/tolerated.csv", "rule,file,count\nfixed-wait,$path,2\n")
        val moved = Config(mapOf("tests" to mapOf("baseline" to "config/tolerated.csv")))

        assertThat(run(moved, "check-baseline", "HEAD")).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("config/tolerated.csv" to "raised-baseline-count")
        assertThat(err.toString().words()).containsSubsequence("2", "fixed-wait", path, "HEAD", "1")
    }

    @Test
    fun `counts a baseline that a revision with a configuration does not have as a raise`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[tests]\n")
        repository.commit()
        run("update-baseline")
        out.reset()

        assertThat(run("check-baseline", "HEAD")).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(out.toString())).containsExactly("HEAD" to "setup-without-baseline")
        assertThat(out.toString()).contains(Baseline.DEFAULT_PATH)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly(Baseline.DEFAULT_PATH to "raised-baseline-count")
        assertThat(err.toString().words()).containsSubsequence("1", "fixed-wait", path, "HEAD", "0")
    }

    @Test
    fun `carries the count of a renamed test file over`() {
        val renamed = "src/test/kotlin/RenamedTest.kt"
        repository.write(path, sleeps(2))
        run("update-baseline")
        repository.commit()
        repository.git("mv", path, renamed)

        val scan = run()
        val update = run("update-baseline")
        val check = run("check-baseline", "HEAD")

        assertThat(listOf(scan, update, check)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(baseline()).containsExactly("fixed-wait,$renamed,2")
    }

    @Test
    fun `carries the count over after a commit that renamed the file without the baseline`() {
        repository.write(path, sleeps(2))
        run("update-baseline")
        repository.commit()
        repository.git("mv", path, "src/test/kotlin/RenamedTest.kt")
        repository.commit()

        assertThat(run()).isEqualTo(CheckResult.EXIT_CLEAN)
    }
}
