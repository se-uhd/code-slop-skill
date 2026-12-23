package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Baseline
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/** The exit codes of the commands of the baseline and of `scan-tests --list`. */
class CommandsTest {
    @TempDir
    lateinit var work: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun run(
        vararg args: String,
        input: String = ""
    ): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), work, ByteArrayInputStream(input.toByteArray()))
        return Cli(terminal).run(args.toList())
    }

    @Test
    fun `the commands of the baseline and the file list take their arguments and exit with their codes`() {
        val repository = Repository(work.resolve("repo"))
        val test = "src/test/kotlin/ATest.kt"
        repository.write(test, "fun a() {\n    Thread.sleep(1)\n}\n")
        repository.commit()
        val root = arrayOf("--root", repository.root.toString())

        val created = run("update-baseline", *root)
        repository.commit()
        repository.write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,$test,2\n")
        val raised = run("check-baseline", "HEAD", *root)
        val lowered = run("update-baseline", *root)
        repository.write(test, "fun a() {\n" + "    Thread.sleep(1)\n".repeat(3) + "}\n")
        val rising = run("update-baseline", *root)
        out.reset()
        val tests = run("scan-tests", "--list", *root)
        val listed = OutputRows.placesAndKinds(out.toString())

        assertThat(listOf(created, raised, lowered, rising, tests)).containsExactly(
            CheckResult.EXIT_CLEAN,
            CheckResult.EXIT_ISSUES,
            CheckResult.EXIT_CLEAN,
            CheckResult.EXIT_ISSUES,
            CheckResult.EXIT_CLEAN
        )
        assertThat(listed).containsExactly(null to "test-file")
        assertThat(run("update-baseline", "extra", *root)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("scan-tests", "--list", "--warnings", *root)).isEqualTo(CheckResult.EXIT_FAILURE)
    }
}
