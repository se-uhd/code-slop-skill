package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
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

/**
 * The commands for the hooks of an agentic coding tool (ADR 017), through the command line: their arguments, their
 * findings or refusals on stderr, and their exit codes.
 */
class HookCommandsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val test = "src/test/kotlin/SleepyTest.kt"

    private fun sleepy(vararg sleeps: Int): String =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n" +
            sleeps.joinToString("") { "    @Test\n    fun t$it() {\n        Thread.sleep($it)\n    }\n" } + "}\n"

    private fun run(
        vararg args: String,
        input: String = "",
        dir: Path = repository.root
    ): Pair<Int, String> {
        val err = ByteArrayOutputStream()
        val terminal =
            Terminal(
                PrintStream(ByteArrayOutputStream()),
                PrintStream(err),
                dir,
                ByteArrayInputStream(input.toByteArray())
            )
        return Cli(terminal).run(args.toList()) to err.toString()
    }

    private fun required() {
        repository.write("code-slop.toml", "[review]\nrequired = true\n")
        repository.commit()
    }

    @Test
    fun `check-files reports a finding of an edited test file on its line with exit code 1, and nothing when clean`() {
        repository.write(test, sleepy())
        repository.commit()
        repository.write(test, sleepy(10))

        val [code, err] = run("check-files", test)
        repository.write(test, sleepy())
        val clean = run("check-files", test)

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$test:6: [fixed-wait]")
        assertThat(clean).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `check-files prints the note on a loosened configuration after its finding`() {
        repository.write("code-slop.toml", "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        repository.write("code-slop.toml", "[hook]\nstop = true\n")

        val [code, err] = run("check-files", "code-slop.toml")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err))
            .containsExactly("code-slop.toml" to "loosened-configuration", null to "advice")
    }

    @Test
    fun `check-changed-files prints the notes on a loosened configuration after its finding`() {
        repository.write("code-slop.toml", "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        repository.write("code-slop.toml", "[hook]\nstop = true\n")

        val [code, err] = run("check-changed-files")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err)).containsExactly(
            "code-slop" to "blocking-issues",
            "code-slop.toml" to "loosened-configuration",
            null to "advice",
            "code-slop.toml" to "changed-configuration-file"
        )
    }

    @Test
    fun `check-files keeps only the findings on the lines that differ from HEAD`() {
        repository.write(test, sleepy(10))
        repository.commit()
        repository.write(test, sleepy(10, 20))

        val [code, err] = run("check-files", test)

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$test:10: [fixed-wait]").doesNotContain("$test:6:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["*.kt binary", "*.kt diff=twice"])
    fun `check-files keeps the findings on the changed lines of a file that an attribute marks binary or converts`(
        attribute: String
    ) {
        repository.git("config", "diff.twice.textconv", "awk '{ print; print }'")
        repository.write(".gitattributes", "$attribute\n")
        repository.write(test, sleepy(10))
        repository.commit()
        repository.write(test, sleepy(10, 20))

        val [code, err] = run("check-files", test)

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$test:10: [fixed-wait]").doesNotContain("$test:6:")
    }

    @Test
    fun `check-files keeps the findings on the changed lines of a file whose name holds glob characters and a colon`() {
        val file = ":S*?[leepyTest.kt"
        repository.write(file, sleepy(10))
        repository.commit()
        repository.write(file, sleepy(10, 20))

        val [code, err] = run("check-files", file)

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$file:10: [fixed-wait]").doesNotContain("$file:6:")
    }

    @Test
    fun `check-files reports a finding without a line once per session, and at every call without a session`() {
        repository.write("docs/adr/template.md", "# Title\n")
        repository.commit()
        repository.write("docs/adr/001-one.md", "One\n")

        val first = run("check-files", "--session", "s-1", "docs/adr/001-one.md")
        val again = run("check-files", "--session", "s-1", "docs/adr/001-one.md")
        val other = run("check-files", "--session", "s-2", "docs/adr/001-one.md")
        val plain = (1..2).map { run("check-files", "docs/adr/001-one.md") }
        repository.write("docs/adr/002-two.md", "Two\n")
        val notes = run("check-files", "--session", "s-1", "docs/adr/002-two.md")

        assertThat(listOf(first, other) + plain).allSatisfy { [code, err] ->
            assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(err).startsWith("docs/adr/001-one.md: [wrong-title] ")
        }
        assertThat(notes.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(notes.second).startsWith("docs/adr/002-two.md: [wrong-title] ")
        assertThat(again).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `check-files exits 0 without a path, for a file that Git ignores, and outside a repository`() {
        repository.write(".gitignore", "private/\n")
        repository.commit()
        repository.write("private/$test", sleepy(10))
        val outside = Files.createDirectories(work.resolve("outside"))
        Files.writeString(outside.resolve("SleepyTest.kt"), sleepy(10))

        val results =
            listOf(
                run("check-files"),
                run("check-files", "private/$test"),
                run("check-files", "SleepyTest.kt", dir = outside)
            )

        assertThat(results).containsOnly(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `every command exits 0 without output outside a repository and writes no state there`() {
        val outside = Files.createDirectories(work.resolve("outside"))
        val calls =
            listOf(
                listOf("check-files", "SleepyTest.kt"),
                listOf("check-changed-files", "--session", "s-1"),
                listOf("check-shell-command"),
                listOf("check-git-directory-paths", ".git/code-slop/x")
            )

        val results = calls.map { run(*it.toTypedArray(), input = "git push --no-verify\n", dir = outside) }

        assertThat(calls.map { it.first() }).containsExactlyInAnyOrderElementsOf(HookCommands.COMMANDS.map { it.name })
        assertThat(results).containsOnly(CheckResult.EXIT_CLEAN to "")
        assertThat(outside.resolve(".git")).doesNotExist()
    }

    @Test
    fun `every command refuses an unknown flag and a command without paths refuses an argument, with exit code 2`() {
        required()
        val calls =
            listOf(
                listOf("check-files", "--sesion", "s-1", "README.md"),
                listOf("check-changed-files", "--bogus"),
                listOf("check-changed-files", "extra"),
                listOf("check-shell-command", "--bogus"),
                listOf("check-shell-command", "extra"),
                listOf("check-git-directory-paths", "--bogus", "README.md")
            )

        val codes = calls.map { run(*it.toTypedArray(), input = "git status\n").first }

        assertThat(calls.zip(codes)).isEqualTo(calls.map { it to CheckResult.EXIT_FAILURE })
    }

    @Test
    fun `scan-commit-tests fails with exit code 2 for a revision that names no commit`() {
        repository.write("README.md", "x\n")
        repository.commit()

        val runs = listOf("no-such-commit", "HEAD~5", "HEAD:README.md").map { run("scan-commit-tests", it) }

        assertThat(runs.map { it.first }).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(runs.flatMap { OutputRows.placesAndKinds(it.second) })
            .containsOnly("code-slop scan-commit-tests" to "unknown-commit")
            .hasSize(3)
        assertThat(run("scan-commit-tests", "HEAD")).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `check-shell-command refuses a push without the hook with exit code 1 where review records are required`() {
        required()

        val [code, err] = run("check-shell-command", input = "git status && git push --no-verify origin main\n")
        val allowed = run("check-shell-command", input = "git push origin main\n")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).startsWith("[no-verify-option] ").contains("`git push --no-verify origin main`")
        assertThat(allowed).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `check-shell-command lets every command run where no configuration requires review records`() {
        repository.write("README.md", "x\n")
        repository.commit()

        val result = run("check-shell-command", input = "git push --no-verify\ngit config core.hooksPath /tmp\n")

        assertThat(result).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `check-shell-command fails with exit code 2 for an argument, since it reads the command from stdin`() {
        required()

        val [code, err] = run("check-shell-command", "git push --no-verify")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err).contains("check-shell-command")
    }

    @Test
    fun `check-git-directory-paths refuses a write into the code-slop folder, named as an argument`() {
        required()
        val record = ".git/code-slop/reviews/r/record.json"

        val [code, err] = run("check-git-directory-paths", record)
        val elsewhere = run("check-git-directory-paths", "docs/notes.md")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).startsWith("[code-slop-folder-change] ").contains(repository.root.resolve(record).toString())
        assertThat(elsewhere).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " "])
    fun `check-git-directory-paths fails with exit code 2 for an empty or a blank path`(path: String) {
        required()

        val [code, err] = run("check-git-directory-paths", "README.md", path)

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err))
            .containsExactly("code-slop check-git-directory-paths" to "usage-error")
    }

    @Test
    fun `check-changed-files blocks again only while the findings are a strict subset of those of its last block`() {
        repository.write(test, sleepy())
        repository.commit()
        repository.write(test, sleepy(10, 20))
        val call = { run("check-changed-files", "--session", "s-1") }

        val first = call()
        val same = call()
        val next = call()
        repository.write(test, sleepy(10))
        val fewer = call()
        val unchanged = call()

        val [block, end] = CheckResult.EXIT_ISSUES to CheckResult.EXIT_CLEAN
        val codes = listOf(first, same, next, fewer, unchanged).map { it.first }
        assertThat(codes).containsExactly(block, end, block, block, end)
        assertThat(OutputRows.placesAndKinds(first.second))
            .startsWith("code-slop" to "blocking-issues", "$test:6" to "fixed-wait", "$test:10" to "fixed-wait")
        assertThat(OutputRows.placesAndKinds(same.second))
            .startsWith("code-slop" to "remaining-issues", "$test:6" to "fixed-wait", "$test:10" to "fixed-wait")
    }

    @Test
    fun `check-changed-files does not block again for fewer findings on other lines, and lists them as remaining`() {
        repository.write(test, sleepy())
        repository.commit()
        repository.write(test, sleepy(10, 20))
        val call = { run("check-changed-files", "--session", "s-1") }

        val first = call()
        repository.write(test, "\n" + sleepy(20))
        val moved = call()

        assertThat(first.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(first.second).contains("$test:6: [fixed-wait]", "$test:10: [fixed-wait]")
        assertThat(moved.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(moved.second))
            .startsWith("code-slop" to "remaining-issues", "$test:7" to "fixed-wait")
    }

    @Test
    fun `check-changed-files reports the findings with exit code 1 where git-hooks-path has a value of another type`() {
        repository.write("code-slop.toml", "[hook]\ngit-hooks-path = ['.githooks']\n")
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
        repository.write(test, sleepy(10))

        val [code, err] = run("check-changed-files")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$test:6: [fixed-wait]").doesNotContain("core.hooksPath")
    }

    @Test
    fun `check-changed-files names the findings of an untracked test file and blocks at each call without a session`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(test, sleepy(10))

        val results = (1..2).map { run("check-changed-files") }

        assertThat(results).allSatisfy { [code, err] ->
            assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(err).startsWith("code-slop: [blocking-issues] ").contains("$test:6: [fixed-wait]")
        }
    }

    @Test
    fun `check-changed-files names a new Markdown file once per session with review-documents`() {
        repository.write("code-slop.toml", "[hook]\nreview-documents = true\n")
        repository.commit()
        repository.write("NOTES.md", "# Notes\n")

        val [code, err] = run("check-changed-files", "--session", "s-1")
        val again = run("check-changed-files", "--session", "s-1")
        val plain = run("check-changed-files")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("NOTES.md: [new-markdown-file]")
        assertThat(again.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(plain).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `scan-commit-tests reports the findings of the test files of a commit with exit code 1`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(test, sleepy(10))
        repository.commit()
        val sleeping = repository.git("rev-parse", "HEAD")
        repository.write("README.md", "y\n")
        repository.commit()

        val [code, err] = run("scan-commit-tests", sleeping)
        val clean = run("scan-commit-tests", "HEAD")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err).contains("$test:6: [fixed-wait]")
        assertThat(clean).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }
}
