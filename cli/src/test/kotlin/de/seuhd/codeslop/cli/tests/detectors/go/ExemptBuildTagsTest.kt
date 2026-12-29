package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/** `[tests.go] exempt-build-tags` names the custom build tags whose test files may sleep and only log. */
class ExemptBuildTagsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun scan(): Int {
        out.reset()
        err.reset()
        val terminal =
            Terminal(PrintStream(out), PrintStream(err), repository.root, ByteArrayInputStream(ByteArray(0)))
        return Cli(terminal).run(listOf("scan-tests"))
    }

    private fun rows(stream: ByteArrayOutputStream) = OutputRows.placesAndKinds(stream.toString())

    private fun findings(path: String) = listOf("$path:9" to "neverfail-test", "$path:10" to "fixed-wait")

    private fun write(
        path: String,
        constraint: String
    ) = repository.write(path, "//go:build $constraint\n\n$BODY")

    @Test
    fun `scans a file with a custom build tag as any other test file`() {
        write("e2e_test.go", "e2e")
        write("probe_test.go", "probe || smoke")

        assertThat(scan()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(rows(err)).containsExactlyElementsOf(findings("e2e_test.go") + findings("probe_test.go"))
    }

    @Test
    fun `exempts only the files that a run with a named tag builds, and prints the reason`() {
        repository.write("code-slop.toml", SETTING + "reason = \"a person runs the probes and reads their log\"\n")
        write("probe_test.go", "probe || smoke")

        val exempt = scan()
        val exemptErrors = rows(err)
        val notes = rows(out)
        val note = out.toString()
        write("e2e_test.go", "e2e")

        assertThat(exempt).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(exemptErrors).isEmpty()
        assertThat(notes).containsExactly("code-slop.toml" to "build-tag-setting")
        assertThat(note).contains("probe", "a person runs the probes and reads their log")
        assertThat(scan()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(rows(err)).containsExactlyElementsOf(findings("e2e_test.go"))
    }

    @Test
    fun `fails without a reason for the named tags, and on another key or type`() {
        write("probe_test.go", "probe")
        repository.write("code-slop.toml", SETTING)
        val bare = scan()
        val bareRows = rows(err)
        repository.write("code-slop.toml", "[tests.go]\nexempt-build-tag = [\"probe\"]\n")
        val misspelled = scan()
        val misspelledRows = rows(err)
        repository.write("code-slop.toml", "[tests.go]\nexempt-build-tags = \"probe\"\n")
        val text = scan()

        assertThat(bare).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(bareRows).containsExactly("code-slop.toml" to "setting-without-reason")
        assertThat(misspelled).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(misspelledRows).containsExactly("code-slop scan-tests" to "unknown-setting")
        assertThat(text).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(rows(err)).containsExactly("code-slop scan-tests" to "invalid-setting")
        assertThat(err.toString()).contains("[tests.go] exempt-build-tags")
    }

    @Test
    fun `passes an empty list without a reason`() {
        repository.write("code-slop.toml", "[tests.go]\nexempt-build-tags = []\n")
        write("probe_test.go", "probe")

        assertThat(scan()).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(rows(err)).containsExactlyElementsOf(findings("probe_test.go"))
    }

    private companion object {
        const val SETTING = "[tests.go]\nexempt-build-tags = [\"probe\"]\n"
        const val BODY =
            "package cart\n\nimport (\n\t\"testing\"\n)\n\n" +
                "func TestPoll(t *testing.T) {\n\ttime.Sleep(time.Second)\n\tt.Log(\"done\")\n}\n"
    }
}
