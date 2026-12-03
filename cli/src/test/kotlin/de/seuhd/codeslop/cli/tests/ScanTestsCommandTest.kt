package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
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
    ): Int =
        ScanTestsCommand(repository.root, config, PrintStream(out), PrintStream(err))
            .run(Options.parse(args.toList(), valued = setOf("--check-baseline-against")))

    private fun baselineAt(path: String) = Config(mapOf("tests" to mapOf("baseline" to path)))

    @Test
    fun `lists the test files among the given files`() {
        repository.write(path, "fun a() {\n}\n")
        repository.write("src/main/kotlin/A.kt", "fun a() {\n}\n")

        val exit = run("--list", path, "src/main/kotlin/A.kt", "README.md")

        assertThat(exit).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString().lines().filter { it.isNotBlank() }).containsExactly(path)
    }

    @Test
    fun `lists the data files of the production code, and compares a test with their values`() {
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

        val listed = run(config, "--list-data")
        val data = out.toString().lines().filter { it.isNotBlank() }
        val plain = run(test)
        val configured = run(config, test)

        assertThat(listed).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(data).containsExactly("docs/messages.json", "mac/products.tsv")
        assertThat(plain).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(configured).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        val lines = err.toString().lines().filter { "[repeats-production-text]" in it }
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

        assertThat(run()).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[0]}:2: [fixed-sleep]") }
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[1]}:2: [fixed-sleep]") }
    }

    @Test
    fun `creates a baseline once and lowers it but never raises it`() {
        repository.write(path, sleeps(2))

        val created = run("--create-baseline")
        val createdOut = out.toString()
        val again = run("--create-baseline")
        val againErr = err.toString()
        repository.write(path, sleeps(1))
        out.reset()
        val lowered = run("--update-baseline")
        val loweredOut = out.toString()
        val loweredBaseline = baseline()
        repository.write(path, sleeps(3))
        err.reset()
        val raised = run("--update-baseline")

        assertThat(listOf(created, again, lowered, raised))
            .containsExactly(
                CheckResult.EXIT_CLEAN,
                CheckResult.EXIT_VIOLATIONS,
                CheckResult.EXIT_CLEAN,
                CheckResult.EXIT_VIOLATIONS
            )
        assertThat(loweredBaseline).containsExactly("fixed-sleep\t$path\t1")
        assertThat(baseline()).containsExactly("fixed-sleep\t$path\t1")
        assertThat(
            listOf(createdOut, againErr, loweredOut)
        ).allSatisfy { assertThat(it).contains(Baseline.DEFAULT_PATH) }
        val refusal = err.toString().lines().filter { it.isNotBlank() }
        assertThat(refusal).hasSize(2)
        assertThat(refusal.first()).contains(path)
    }

    @Test
    fun `fails when the baseline allows more than in the base revision`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        repository.commit()
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t2\n")

        assertThat(run("--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains(path)
    }

    @Test
    fun `passes the first baseline against a revision without code-slop, and names a revision without a baseline`() {
        repository.write(path, sleeps(1))
        repository.commit()
        val before = repository.git("rev-parse", "HEAD").trim()
        repository.write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.tsv\"\n")
        repository.commit()
        repository.write("ci/baseline.tsv", "fixed-sleep\t$path\t1\n")
        val config = Config.load(repository.root)

        val adoption = run(config, "--check-baseline-against", before)
        val adopted = run(config, "--check-baseline-against", "HEAD")

        assertThat(listOf(adoption, adopted)).containsExactly(CheckResult.EXIT_CLEAN, CheckResult.EXIT_VIOLATIONS)
        assertThat(out.toString().lines().filter { it.isNotBlank() }).satisfiesExactly(
            { assertThat(it).startsWith(before).contains("no baseline, configuration, or vendored copy", "adopts") },
            { assertThat(it).startsWith("HEAD sets up code-slop without ci/baseline.tsv") }
        )
    }

    @Test
    fun `fails a configuration removed and added again with a higher baseline against the base before both`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t1\n")
        repository.commit()
        val base = repository.git("rev-parse", "HEAD").trim()
        repository.git("rm", "-q", "code-slop.toml", Baseline.DEFAULT_PATH)
        repository.commit()
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t2\n")
        val config = Config.load(repository.root)

        assertThat(run(config, "--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(run(config, "--check-baseline-against", base)).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("allows 2 of fixed-sleep in $path, $base 1")
    }

    @Test
    fun `fails when the configuration checks less than in the base revision, and passes the same one`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        val off = Config(mapOf("tests" to mapOf("rules" to mapOf("fixed-sleep" to mapOf("enabled" to false)))))

        val same = run(Config.load(repository.root), "--check-baseline-against", "HEAD")
        val loosened = run(off, "--check-baseline-against", "HEAD")

        assertThat(same).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(loosened).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .containsExactlyInAnyOrder(
                "code-slop.toml: [change-weakens-test] Against HEAD, the configuration turns off fixed-sleep.",
                "code-slop.toml: [change-weakens-test] Against HEAD, the configuration removes [exemptions] after, " +
                    "so a plain " +
                    "exemption comment counts."
            )
    }

    @Test
    fun `names a line of the baseline that is no entry, and refuses to update the baseline`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        val file = repository.root.resolve(Baseline.DEFAULT_PATH)
        Files.writeString(file, Files.readString(file).replace("fixed-sleep\t$path\t1", "fixed-sleep $path 1"))
        repository.commit()
        err.reset()

        val scan = run()
        val update = run("--update-baseline")
        val check = run("--check-baseline-against", "HEAD")

        assertThat(listOf(scan, update, check))
            .containsExactly(CheckResult.EXIT_VIOLATIONS, CheckResult.EXIT_FAILURE, CheckResult.EXIT_FAILURE)
        assertThat(err.toString().lines().filter { it.startsWith("${Baseline.DEFAULT_PATH}:2: ") }).hasSize(3)
        assertThat(Files.readString(repository.root.resolve(Baseline.DEFAULT_PATH))).contains("fixed-sleep $path 1")
    }

    @Test
    fun `fails on an error that the baseline does not allow`() {
        repository.write(path, sleeps(1))

        assertThat(run()).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `refuses a baseline outside the repository and leaves the file as it is`() {
        repository.write(path, "class ATest\n")
        val notes = Files.writeString(work.resolve("notes.txt"), "my notes\n")

        val codes = listOf("--create-baseline", "--update-baseline").map { run(baselineAt("../notes.txt"), it) }
        val refusals = err.toString().lines().filter { it.isNotBlank() }
        err.reset()
        val scan = run(baselineAt("../notes.txt"))

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(refusals).hasSize(2).allSatisfy { assertThat(it).contains("../notes.txt") }
        assertThat(scan).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("../notes.txt")
        assertThat(Files.readString(notes)).isEqualTo("my notes\n")
    }

    @Test
    fun `updates only a file that is a baseline`() {
        repository.write(path, "class ATest\n")
        repository.write("README.md", "# Readme\n")

        val code = run(baselineAt("README.md"), "--update-baseline")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("README.md")
        assertThat(Files.readString(repository.root.resolve("README.md"))).isEqualTo("# Readme\n")
    }

    @Test
    fun `prints the errors, and the candidates only on request`() {
        repository.write(path, "fun a() {\n    Thread.sleep(1)\n    val now = Instant.now()\n}\n")

        val plain = run()
        val printed = out.toString()
        run("--candidates")

        assertThat(plain).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("$path:2:")
        assertThat(printed).doesNotContain("[uncontrolled-clock-or-locale]")
        assertThat(out.toString()).contains("$path:3: [uncontrolled-clock-or-locale]")
    }

    @Test
    fun `names the baseline when it tolerates errors`() {
        repository.write(path, sleeps(1))
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t1\n")

        assertThat(run()).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).contains(Baseline.DEFAULT_PATH)
    }

    @Test
    fun `fails on a test file that it cannot read`() {
        assertThat(run("src/test/kotlin/Missing.kt")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("src/test/kotlin/Missing.kt")
    }

    @Test
    fun `takes an absolute path inside the root as a relative one`() {
        repository.write(path, sleeps(1))

        assertThat(run(repository.root.resolve(path).toString())).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).startsWith("$path:2:")
    }

    @Test
    fun `takes an absolute path through a symbolic link to the root as a relative one, with its baseline`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        val link = Files.createSymbolicLink(work.resolve("link"), repository.root)
        val missing = link.resolve("src/test/kotlin/Missing.kt").toString()

        val exit = run(link.resolve(path).toString(), missing)

        val unread =
            err
                .toString()
                .lines()
                .filter { it.isNotBlank() }
                .map { it.substringBefore(':') }
        assertThat(exit).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(unread).containsExactly("src/test/kotlin/Missing.kt")
        assertThat(out.toString()).contains("1 errors are tolerated")
    }

    @Test
    fun `drops the baseline entry of a file without errors and names a file whose count rose`() {
        val other = "src/test/kotlin/BTest.kt"
        repository.write(path, sleeps(1))
        repository.write(other, sleeps(1))
        run("--create-baseline")
        repository.write(path, sleeps(0))

        val lowered = run("--update-baseline")
        val loweredBaseline = baseline()
        repository.write(path, sleeps(1))
        val raised = run("--update-baseline")

        assertThat(lowered).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(loweredBaseline).containsExactly("fixed-sleep\t$other\t1")
        assertThat(raised).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains(path).doesNotContain(other)
    }

    @Test
    fun `passes when the base revision allows as much`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        repository.commit()

        out.reset()
        val same = run("--check-baseline-against", "HEAD")

        assertThat(same).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(Baseline.read(repository.root.resolve(Baseline.DEFAULT_PATH)).counts).hasSize(1)
        assertThat(err.toString()).isEmpty()
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `shows the exemption comment in the comment form of the repository`() {
        repository.write(path, sleeps(1))
        repository.write("tests/a.bats", "@test \"a\" {\n  sleep 1\n}\n")
        val after = Config(mapOf("exemptions" to mapOf("after" to listOf("ADR-\\d{3} "))))

        run()
        val plain = out.toString()
        out.reset()
        run(after)

        assertThat(
            plain
        ).contains("# code-slop: allow fixed-sleep <reason>", "// code-slop: allow fixed-sleep <reason>")
        assertThat(out.toString()).contains("// ADR-NNN code-slop: allow fixed-sleep <reason>")
    }

    @Test
    fun `fails when the revision of the baseline guard is missing`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        repository.commit()

        assertThat(run("--check-baseline-against", "origin/main")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("origin/main")
    }

    @Test
    fun `compares a moved baseline with the baseline of the revision at its old path`() {
        repository.write(path, sleeps(2))
        repository.write(Baseline.DEFAULT_PATH, "fixed-sleep\t$path\t1\n")
        repository.commit()
        repository.write("config/tolerated.tsv", "fixed-sleep\t$path\t2\n")
        val moved = Config(mapOf("tests" to mapOf("baseline" to "config/tolerated.tsv")))

        assertThat(run(moved, "--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `counts a baseline that a revision with a configuration does not have as a raise`() {
        repository.write(path, sleeps(1))
        repository.write("code-slop.toml", "[tests]\n")
        repository.commit()
        run("--create-baseline")
        out.reset()

        assertThat(run("--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(out.toString()).contains("HEAD", Baseline.DEFAULT_PATH)
    }

    @Test
    fun `carries the count of a renamed test file over`() {
        val renamed = "src/test/kotlin/RenamedTest.kt"
        repository.write(path, sleeps(2))
        run("--create-baseline")
        repository.commit()
        repository.git("mv", path, renamed)

        val scan = run()
        val update = run("--update-baseline")
        val check = run("--check-baseline-against", "HEAD")

        assertThat(listOf(scan, update, check)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(baseline()).containsExactly("fixed-sleep\t$renamed\t2")
    }

    @Test
    fun `carries the count over after a commit that renamed the file without the baseline`() {
        repository.write(path, sleeps(2))
        run("--create-baseline")
        repository.commit()
        repository.git("mv", path, "src/test/kotlin/RenamedTest.kt")
        repository.commit()

        assertThat(run()).isEqualTo(CheckResult.EXIT_CLEAN)
    }
}
