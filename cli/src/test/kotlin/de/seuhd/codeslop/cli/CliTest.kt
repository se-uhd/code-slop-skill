package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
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

    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"
    private val report = Path.of(CliTest::class.java.getResource("/mutation/pitest/mutations.xml")!!.toURI()).toString()

    private fun run(
        vararg args: String,
        input: String = "",
        dir: Path = work
    ): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), dir, ByteArrayInputStream(input.toByteArray()))
        return Cli(terminal).run(args.toList())
    }

    private fun errors(): List<String> = err.toString().lines().filter { it.isNotBlank() }

    @Test
    fun `prints the version`() {
        assertThat(run("--version")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).startsWith("code-slop ")
        assertThat(out.toString().removePrefix("code-slop ")).isNotBlank()
    }

    @ParameterizedTest
    @ValueSource(strings = ["nonsense", "version", "check-commit", "install", "mutation"])
    fun `fails with the usage on an unknown command, also a command of an earlier release`(command: String) {
        assertThat(run(command)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).startsWith("Usage:")
    }

    @Test
    fun `fails with the usage without a command`() {
        assertThat(run()).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).startsWith("Usage:")
    }

    @Test
    fun `prints on stdout with 0 on --help the usage that a call without a command prints on stderr`() {
        run()
        val usage = err.toString()
        err.reset()

        assertThat(run("--help")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).isEqualTo(usage)
        assertThat(err.toString()).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "check-markdown",
            "check-comments",
            "scan-tests",
            "record-changed-files",
            "check-files",
            "check-changed-files",
            "check-shell-command",
            "check-git-directory-paths",
            "install-vendored-copy",
            "check-vendored-copy",
            "summarize-mutants"
        ]
    )
    fun `prints the usage of a command on stdout and exits with 0 on --help`(command: String) {
        assertThat(
            run(command, "--root", work.resolve("missing").toString(), "--help")
        ).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(
            out
                .toString()
                .lines()
                .first()
                .split(" ")
                .take(3)
        ).containsExactly("Usage:", "code-slop", command)
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `names the options of a repository after the commands that take them`() {
        run("scan-tests", "--help")
        val scan = out.toString()
        out.reset()
        run("summarize-mutants", "--help")

        assertThat(scan).contains("--config <file>")
        assertThat(out.toString()).doesNotContain("--config")
    }

    @Test
    fun `names the file and the reason of an error of the file system`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(".claude", "a file where install writes a directory\n")
        repository.write("code-slop.toml", "[install]\n${InstallLayout.TOML}")
        repository.commit()

        val code = run("install-vendored-copy", "--root", repository.root.toString())

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("code-slop install-vendored-copy" to "unreadable-file")
        assertThat(err.toString()).containsPattern("""/\.claude\S*: \S""").doesNotContain("Exception")
    }

    @Test
    fun `names in the usage of all commands each command that prints its usage`() {
        run("--help")
        val commands =
            out
                .toString()
                .lines()
                .filter { COMMAND.matches(it) }
                .map { it.trim().substringBefore(' ') }

        val pages =
            commands.map { command ->
                out.reset()
                run(command, "--help") to out.toString()
            }

        assertThat(commands).hasSize(COMMANDS).containsAll(Checks.all.map { it.name })
        assertThat(pages).allMatch { [code, page] -> code == CheckResult.EXIT_CLEAN && page.startsWith("Usage:") }
        assertThat(pages).allMatch { [_, page] -> SUMMARY.containsMatchIn(page) }
    }

    @Test
    fun `names every check and every place of the configuration in the usage`() {
        run()

        val commands = err.toString().lines().map { it.trim().substringBefore(' ') }
        assertThat(commands).containsAll(Checks.all.map { it.name })
        assertThat(err.toString().replace(Regex("\\s+"), " ")).contains(Config.FILE_NAMES)
    }

    @Test
    fun `fails on an unknown option and a missing value`() {
        Repository(work)

        assertThat(run("scan-tests", "--nonsense")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(run("summarize-mutants", "--tool")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop scan-tests" to "unknown-option",
            "code-slop summarize-mutants" to "missing-option-value"
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["suggest-tools", "install-vendored-copy", "check-vendored-copy", "update-baseline"])
    fun `a command without arguments names itself and the stray argument in its usage error`(command: String) {
        val code = run(command, "stray")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("code-slop $command" to "usage-error")
        assertThat(err.toString()).contains("] $command ", "stray")
    }

    @Test
    fun `suggest-tools, check-push with a range, and summarize-mutants refuse an unknown flag with exit code 2`() {
        val repository = Repository(work)
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write("README.md", "y\n")
        repository.commit()
        val calls =
            listOf(
                listOf("suggest-tools"),
                listOf("check-push", "HEAD~1..HEAD"),
                listOf("summarize-mutants", "--tool", "pitest", report)
            )

        val known = calls.map { run(*it.toTypedArray()) }
        err.reset()
        val unknown = calls.map { run(*(it + "--bogus").toTypedArray()) }

        assertThat(known).doesNotContain(CheckResult.EXIT_FAILURE)
        assertThat(unknown).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop suggest-tools" to "unknown-option",
            "code-slop check-push" to "unknown-option",
            "code-slop summarize-mutants" to "unknown-option"
        )
    }

    @Test
    fun `refuses a mutation report of another tool, a broken one, and a missing one`() {
        Files.writeString(work.resolve("gremlins.json"), "{\"files\": [{\"file_name\": \"a.go\", \"mutations\": []}]}")
        Files.writeString(work.resolve("broken.json"), "{\"files\": ")

        val codes =
            listOf("gremlins.json", "broken.json", "missing.json").map {
                run("summarize-mutants", "--tool", "stryker", it)
            }

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .hasSize(3)
            .containsOnly("code-slop summarize-mutants" to "usage-error")
    }

    @Test
    fun `fails on a configuration that is not TOML, also one that defines a table twice, and names the line`() {
        val repository = Repository(work)
        val codes =
            listOf("[tests\n", "[tests]\nexclude = []\n[tests]\ndata = []\n").map { text ->
                repository.write("code-slop.toml", text)
                run("scan-tests", "--root", repository.root.toString())
            }

        assertThat(codes).containsExactly(CheckResult.EXIT_FAILURE, CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop scan-tests" to "invalid-configuration",
            "code-slop scan-tests" to "invalid-configuration"
        )
        assertThat(errors().map { valuesIn(it, "line 1:", "line 3:") })
            .containsExactly(listOf("line 1:"), listOf("line 3:"))
    }

    @Test
    fun `fails on a date for a key of another type and names the key`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[comments]\nmax-line-length = 1979-05-27\n")

        val code = run("check-comments", "--root", repository.root.toString())

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("code-slop check-comments" to "invalid-setting")
        assertThat(errors().map { valuesIn(it, "[comments]", "max-line-length", "1979-05-27") })
            .containsExactly(listOf("[comments]", "max-line-length", "1979-05-27"))
    }

    @Test
    fun `fails with exit code 2 on a key that no reader takes, also one of an earlier release, and names it`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write("config/old.toml", "[markdown]\nfiles = \"tree\"\n")
        repository.write("vendor.toml", "[vendor]\n${InstallLayout.TOML}runner = \"tools/run-code-slop.sh\"\n")
        val root = repository.root.toString()

        val codes =
            listOf(
                run("scan-tests", "--root", root),
                run("check-comments", "--root", root),
                run("scan-tests", "--root", root, "--config", "config/old.toml"),
                run("install-vendored-copy", "--root", root, "--config", "vendor.toml")
            )

        val files = arrayOf("code-slop.toml", "config/old.toml", "vendor.toml")
        val keys = arrayOf("exemptions", "[markdown]", "files", "vendor")
        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop scan-tests" to "unknown-setting",
            "code-slop check-comments" to "unknown-setting",
            "code-slop scan-tests" to "unknown-setting",
            "code-slop install-vendored-copy" to "unknown-setting"
        )
        assertThat(errors().map { valuesIn(it, *files, *keys) }).containsExactly(
            listOf("code-slop.toml", "exemptions"),
            listOf("code-slop.toml", "exemptions"),
            listOf("config/old.toml", "[markdown]", "files"),
            listOf("vendor.toml", "vendor")
        )
    }

    @Test
    fun `fails with exit code 2 on rules and an exclude of the tests of the wrong type, and names the key`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "rules = \"off\"\n")
        val rules = run("scan-tests", "--root", repository.root.toString())
        repository.write("code-slop.toml", "[tests]\nexclude = [{ path = 3, reason = \"generated\" }]\n")
        val exclude = run("scan-tests", "--root", repository.root.toString())

        assertThat(listOf(rules, exclude)).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop scan-tests" to "invalid-setting",
            "code-slop scan-tests" to "invalid-setting"
        )
        assertThat(errors().map { valuesIn(it, "rules", "\"off\"", "[tests.exclude]", "path", "3") })
            .containsExactly(listOf("rules", "\"off\""), listOf("[tests.exclude]", "path", "3"))
    }

    @Test
    fun `refuses a rule that a reason without a letter turns off, with exit code 1`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[rules.neverfail-test]\nenabled = false\nreason = \"--\"\n")

        val code = run("scan-tests", "--root", repository.root.toString())

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err.toString().lines())
            .anySatisfy { assertThat(it).startsWith("code-slop.toml: [rule-turned-off-without-reason]") }
    }

    @Test
    fun `fails on a repository with two configuration files, also for the baseline guard`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[tests]\n")
        repository.write("config/code-slop.toml", "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()

        val scan = run("scan-tests", "--root", repository.root.toString())
        val guard = run("check-baseline", "HEAD", "--root", repository.root.toString())

        assertThat(listOf(scan, guard)).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop scan-tests" to "several-configuration-files",
            "code-slop check-baseline" to "several-configuration-files"
        )
        assertThat(errors().map { valuesIn(it, "code-slop.toml", "config/code-slop.toml") })
            .containsOnly(listOf("code-slop.toml", "config/code-slop.toml"))
    }

    @Test
    fun `runs a check by its name`() {
        val repository = Repository(work)

        assertThat(run("check-markdown", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `prints a check that cannot run on stderr with exit code 2`() {
        val repository = Repository(work)

        val code = run("check-markdown", "--root", repository.root.toString(), "missing.md")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly("missing.md" to "missing-file")
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `ends a command with an error with exit code 2 and names the command`() {
        Repository(work)

        val code = run("check-files", "a\u0000b.md")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .containsExactly("code-slop check-files" to "internal-error")
        assertThat(out.toString()).isEmpty()
    }

    private val goSleep = "package a\n\nimport \"time\"\n\nfunc TestA(t *testing.T) {\n\ttime.Sleep(time.Second)\n}\n"

    @Test
    fun `scans the tests of a repository`() {
        val repository = Repository(work)
        repository.write("a_test.go", goSleep)

        assertThat(run("scan-tests", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err.toString()).contains("a_test.go:6: [fixed-wait]")
    }

    @Test
    fun `a check and the scan read the files below a folder, and a folder without files passes`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"kotlin\"]\n")
        repository.write("src/main/kotlin/A.kt", "// Uses the cache always.\nfun f(x: Int) = x + 1\n")
        repository.write(sleepyTest, sleepy)
        Files.createDirectories(work.resolve("empty"))
        val root = repository.root.toString()

        val comments = run("check-comments", "--root", root, "src/main")
        val scan = run("scan-tests", "--root", root, "src/test")
        val empty = run("check-comments", "--root", root, "empty")

        assertThat(listOf(comments, scan, empty))
            .containsExactly(CheckResult.EXIT_ISSUES, CheckResult.EXIT_ISSUES, CheckResult.EXIT_CLEAN)
        assertThat(err.toString()).contains("src/main/kotlin/A.kt:1:", "$sleepyTest:6: [fixed-wait]")
    }

    @Test
    fun `takes the worktree of the working directory as the root`() {
        val repository = Repository(work)
        repository.write("a_test.go", goSleep)
        val sub = Files.createDirectories(work.resolve("sub"))

        assertThat(run("scan-tests", dir = sub)).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(err.toString()).contains("a_test.go:6: [fixed-wait]")
    }

    @Test
    fun `reads the configuration that the option names`() {
        val repository = Repository(work)
        repository.write("a_test.go", goSleep)
        repository.write(
            "config/slop.toml",
            "[rules.flaky-test]\nenabled = false\nreason = \"an old test\"\n"
        )

        val code = run("scan-tests", "--root", repository.root.toString(), "--config", "config/slop.toml")

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `vendors the plugin with the version of the command line and checks the copies`() {
        val repository = Repository(work)
        val root = repository.root.toString()
        run("--version")
        val version = out.toString().trim().removePrefix("code-slop ")
        out.reset()

        repository.write("code-slop.toml", "[install]\n${InstallLayout.TOML}")
        val before = run("check-vendored-copy", "--root", root)
        val write = run("install-vendored-copy", "--root", root)
        val after = run("check-vendored-copy", "--root", root)

        assertThat(listOf(before, write, after))
            .containsExactly(CheckResult.EXIT_ISSUES, CheckResult.EXIT_CLEAN, CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(out.toString())).contains(InstallLayout.WRAPPER_SCRIPT to "written-file")
        assertThat(out.toString().lines().first { "[written-file]" in it }).contains("code-slop $version.")
    }

    @Test
    fun `summarizes the report of a mutation tool`() {
        assertThat(run("summarize-mutants", "--tool", "pitest", report)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).contains("a/b/Price.kt:14", "a.b.PriceTest.[method:prints()]")
    }

    @Test
    fun `fails on an unknown mutation tool and without exactly one report`() {
        val codes =
            listOf(
                run("summarize-mutants", "--tool", "nonsense", "report.xml"),
                run("summarize-mutants", "report.xml"),
                run("summarize-mutants", "--tool", "pitest"),
                run("summarize-mutants", "--tool", "pitest", report, report)
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(out.toString()).isEmpty()
        assertThat(OutputRows.placesAndKinds(err.toString()))
            .hasSize(4)
            .containsOnly("code-slop summarize-mutants" to "usage-error")
        assertThat(errors().first()).contains("pitest", "stryker", "gremlins")
    }

    @Test
    fun `names the file of an I-O error in one line with exit code 2`() {
        val codes =
            listOf(
                run("check-markdown", "--root", work.resolve("missing").toString()),
                run("scan-tests", "--root", work.toString(), "--config", "missing.toml")
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop check-markdown" to "unreadable-file",
            "code-slop scan-tests" to "unreadable-file"
        )
        assertThat(errors()).allMatch { "missing" in it }
    }

    @Test
    fun `a check refuses an unknown or removed option and a named file that does not exist`() {
        val root = Repository(work).root.toString()

        val codes =
            listOf(
                run("check-markdown", "--fixx", "--root", root),
                run("check-comments", "--drafts", "--root", root),
                run("check-markdown", "--root", root, "nosuch.md"),
                run("check-comments", "--root", root, "nosuch.kt")
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err.toString())).containsExactly(
            "code-slop check-markdown" to "unknown-option",
            "code-slop check-comments" to "unknown-option",
            "nosuch.md" to "missing-file",
            "nosuch.kt" to "missing-file"
        )
        assertThat(err.toString()).contains("--fixx", "--drafts")
    }

    private companion object {
        val COMMAND = Regex("""^ {2}[a-z][a-z-]+ .*""")
        val SUMMARY = Regex("""\n\n[A-Z][^\n]+\.(?:\n|$)""")
        const val COMMANDS = 18
    }
}
