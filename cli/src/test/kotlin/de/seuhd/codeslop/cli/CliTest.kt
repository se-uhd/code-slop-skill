package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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

    @ParameterizedTest
    @ValueSource(
        strings = [
            """"hook_event_name":"Stop","cwd":"/tmp\u0000x"""",
            """"tool_name":"Edit","tool_input":{"file_path":"a\u0000Test.kt"}""",
            """"tool_name":"Bash","tool_input":{"command":"cd a\u0000b && git commit"}""",
            """"tool_name":"apply_patch","tool_input":{"command":"*** Add File: a\u0000.md"}"""
        ]
    )
    fun `ignores a path with a NUL character in a hook event`(event: String) {
        val repository = Repository(work)
        val exitCode = run("hook", "--root", repository.root.toString(), input = "{$event}")

        assertThat(exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `turns an error of the dispatcher into one line and exit code 1`() {
        val repository = Repository(work)
        repository.write("a.kt", "val a = 1\n")
        Files.writeString(repository.root.resolve(".git/code-slop"), "a file where the state directory belongs\n")
        val event = """{"tool_name":"Edit","tool_input":{"file_path":"a.kt"},"cwd":"${repository.root}"}"""

        assertThat(run("hook", "--root", repository.root.toString(), input = event)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().trim().lines()).singleElement().asString().startsWith("code-slop hook:")
    }

    @Test
    fun `scans the tests of a repository`() {
        val repository = Repository(work)
        repository.write("a_test.go", "package a\n\nfunc Testa(t *testing.T) {\n}\n")

        assertThat(run("scan-tests", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("a_test.go:3: [N2]")
    }
}
