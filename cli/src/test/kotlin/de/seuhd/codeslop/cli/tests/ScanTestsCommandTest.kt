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
    private val err = ByteArrayOutputStream()
    private val out = ByteArrayOutputStream()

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
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[0]}:2: [I5]") }
        assertThat(err.toString().lines()).anyMatch { it.startsWith("${quoted[1]}:2: [I5]") }
    }

    @Test
    fun `creates a baseline once and lowers it but never raises it`() {
        repository.write(path, sleeps(2))

        val created = run("--create-baseline")
        val again = run("--create-baseline")
        repository.write(path, sleeps(1))
        val lowered = run("--update-baseline")
        val loweredBaseline = baseline()
        repository.write(path, sleeps(3))
        val raised = run("--update-baseline")

        assertThat(listOf(created, again, lowered, raised))
            .containsExactly(
                CheckResult.EXIT_CLEAN,
                CheckResult.EXIT_VIOLATIONS,
                CheckResult.EXIT_CLEAN,
                CheckResult.EXIT_VIOLATIONS
            )
        assertThat(loweredBaseline).containsExactly("I5\t$path\t1")
        assertThat(baseline()).containsExactly("I5\t$path\t1")
    }

    @Test
    fun `fails when the baseline allows more than in the base revision`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        repository.commit()
        repository.write(Baseline.DEFAULT_PATH, "I5\t$path\t2\n")

        assertThat(run("--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains(path)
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
        val scan = run(baselineAt("../notes.txt"))

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(scan).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(Files.readString(notes)).isEqualTo("my notes\n")
    }

    @Test
    fun `updates only a file that is a baseline`() {
        repository.write(path, "class ATest\n")
        repository.write("README.md", "# Readme\n")

        val code = run(baselineAt("README.md"), "--update-baseline")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(Files.readString(repository.root.resolve("README.md"))).isEqualTo("# Readme\n")
    }

    @Test
    fun `shows the escape hatch in the comment form of the repository`() {
        repository.write(path, sleeps(1))
        repository.write("tests/a.bats", "@test \"a\" {\n  sleep 1\n}\n")
        val after = Config(mapOf("escape-hatch" to mapOf("after" to listOf("ADR-\\d{3} "))))

        run()
        val plain = out.toString()
        out.reset()
        run(after)

        assertThat(plain).contains("# code-slop: allow I5 <reason>", "// code-slop: allow I5 <reason>")
        assertThat(out.toString()).contains("// ADR-NNN code-slop: allow I5 <reason>")
    }

    @Test
    fun `fails when the revision of the baseline guard is missing`() {
        repository.write(path, sleeps(1))
        run("--create-baseline")
        repository.commit()

        assertThat(run("--check-baseline-against", "origin/main")).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `compares a moved baseline with the baseline of the revision at its old path`() {
        repository.write(path, sleeps(2))
        repository.write(Baseline.DEFAULT_PATH, "I5\t$path\t1\n")
        repository.commit()
        repository.write("config/tolerated.tsv", "I5\t$path\t2\n")
        val moved = Config(mapOf("tests" to mapOf("baseline" to "config/tolerated.tsv")))

        assertThat(run(moved, "--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `counts a baseline that the revision does not have as a raise`() {
        repository.write(path, sleeps(1))
        repository.commit()
        run("--create-baseline")

        assertThat(run("--check-baseline-against", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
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
        assertThat(baseline()).containsExactly("I5\t$renamed\t2")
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
