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

    private val repository by lazy { Repository(work) }
    private val path = "src/test/kotlin/ATest.kt"
    private val err = ByteArrayOutputStream()

    private fun run(vararg args: String): Int =
        ScanTestsCommand(repository.root, Config.EMPTY, PrintStream(ByteArrayOutputStream()), PrintStream(err))
            .run(Options.parse(args.toList(), valued = setOf("--check-baseline-against")))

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
}
