package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class CliTest {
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
    fun `prints the version`() {
        assertThat(run("--version")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).startsWith("code-slop ")
    }

    @Test
    fun `fails with the usage on an unknown command`() {
        assertThat(run("nonsense")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).startsWith("Usage:")
    }

    @Test
    fun `fails on an unknown option and a missing value`() {
        Repository(work)

        assertThat(run("scan-tests", "--nonsense")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("mutation", "--tool")).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `refuses a mutation report of another tool, a broken one, and a missing one`() {
        Files.writeString(work.resolve("gremlins.json"), "{\"files\": [{\"file_name\": \"a.go\", \"mutations\": []}]}")
        Files.writeString(work.resolve("broken.json"), "{\"files\": ")

        val codes =
            listOf("gremlins.json", "broken.json", "missing.json").map { run("mutation", "--tool", "stryker", it) }

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .hasSize(3)
            .allMatch { it.startsWith("code-slop mutation:") }
    }

    @Test
    fun `fails on a configuration that is not TOML`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[tests\n")

        assertThat(run("scan-tests", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `runs a check by its name`() {
        val repository = Repository(work)

        assertThat(run("check-markdown", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `ignores a hook event that is no JSON`() {
        assertThat(run("hook", input = "no json")).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `scans the tests of a repository`() {
        val repository = Repository(work)
        repository.write("a_test.go", "package a\n\nfunc Testa(t *testing.T) {\n}\n")

        assertThat(run("scan-tests", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("a_test.go:3: [N2]")
    }
}
