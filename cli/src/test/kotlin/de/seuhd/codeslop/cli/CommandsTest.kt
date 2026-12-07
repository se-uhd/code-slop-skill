package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** The exit codes of the subcommands that report a result: `writing-rules`, `check-text`, and a mode of `mutation`. */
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
    fun `writing-rules fails the check of a copy that is missing until it writes the copy`() {
        Files.createDirectories(work.resolve("config"))
        Files.createDirectories(work.resolve("source/shared"))
        Files.writeString(
            work.resolve("config/writing-rules.toml"),
            "[source]\nversion = '2026-11'\ntarget = 'out'\n\n[[copy]]\nfile = 'shared/format.md'\n"
        )
        Files.writeString(work.resolve("source/shared/format.md"), "# Format\n")
        val args = arrayOf("--root", work.toString(), "--source", work.resolve("source").toString())

        assertThat(run("writing-rules", "--check", *args)).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(work.resolve("out/format.md")).doesNotExist()
        assertThat(run("writing-rules", *args)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(run("writing-rules", "--check", *args)).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `check-text refuses a brief with a thing as the actor and passes a brief with a person`() {
        assertThat(run("check-text", "--kind", "brief", input = "Keep the option that the record chose.\n"))
            .isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(run("check-text", "--kind", "brief", input = "Keep the option that the maintainer chose.\n"))
            .isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `check-text checks a text of a kind from a file or the standard input, and refuses an unknown kind`() {
        Files.writeString(work.resolve("body.md"), "Adds the parser.\n")

        val file = run("check-text", "--kind", "post", "--root", work.toString(), "body.md")
        val stdin = run("check-text", "--kind", "reply", "--root", work.toString(), input = "Done.\n")
        val unknown = run("check-text", "--kind", "letter", "--root", work.toString())

        assertThat(listOf(file, stdin)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(unknown).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("letter", "reply")
    }

    @Test
    fun `check-text fails a reply that leaves work for later where the session switches the rule on`() {
        Files.writeString(work.resolve("code-slop.toml"), "[session]\ndeferred-work = true\n")
        val reply = "Left for later: I did not update the changelog.\n"

        val code = run("check-text", "--kind", "reply", "--root", work.toString(), input = reply)

        assertThat(code).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(out.toString() + err.toString()).contains("stdin:1:", "(no-deferred-work:")
    }

    @Test
    fun `a mode of another tool names the tools whose reports it reads`() {
        Files.writeString(work.resolve("report.json"), "{}")

        assertThat(run("mutation", "--tool", "stryker", "--targets", "report.json")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().substringAfter("--targets")).contains("pit").doesNotContain("stryker", "gremlins")
    }
}
