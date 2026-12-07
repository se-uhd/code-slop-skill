package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.Events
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
import kotlin.io.path.readText

class CliTest {
    @TempDir
    lateinit var work: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"

    private fun run(
        vararg args: String,
        input: String = "",
        dir: Path = work
    ): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), dir, ByteArrayInputStream(input.toByteArray()))
        return Cli(terminal).run(args.toList())
    }

    @ParameterizedTest
    @ValueSource(strings = ["--version", "version"])
    fun `prints the version`(command: String) {
        assertThat(run(command)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).startsWith("code-slop ")
        assertThat(out.toString().removePrefix("code-slop ")).isNotBlank()
    }

    @Test
    fun `fails with the usage on an unknown command`() {
        assertThat(run("nonsense")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).startsWith("Usage:")
    }

    @Test
    fun `checks a text of a kind from a file or the standard input, and refuses an unknown kind`() {
        Files.writeString(work.resolve("body.md"), "Adds the parser.\n")

        val file = run("check-text", "--kind", "post", "--root", work.toString(), "body.md")
        val stdin = run("check-text", "--kind", "reply", "--root", work.toString(), input = "Done.\n")
        val unknown = run("check-text", "--kind", "letter", "--root", work.toString())

        assertThat(listOf(file, stdin)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(unknown).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("letter", "reply")
    }

    @Test
    fun `fails a reply that leaves work for later where the session switches the rule on`() {
        Files.writeString(work.resolve("code-slop.toml"), "[session]\ndeferred-work = true\n")
        val reply = "Left for later: I did not update the changelog.\n"

        val code = run("check-text", "--kind", "reply", "--root", work.toString(), input = reply)

        assertThat(code).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(out.toString() + err.toString()).contains("stdin:1:", "(no-deferred-work:")
    }

    @Test
    fun `runs only the parts of the session with --session`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("code-slop.toml", "[hook]\nposts = true\n")
        repository.commit()
        val event = Events.text("claude", "pre-tool-use-bash", repository.root, command = "gh pr create --body x")

        val code = run("hook", "--root", repository.root.toString(), "--session", input = event)

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString() + err.toString()).isEmpty()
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
            "check-commit",
            "check-markdown",
            "check-comments",
            "check-messages",
            "scan-tests",
            "hook",
            "check-text",
            "vendor",
            "mutation",
            "catalog",
            "writing",
            "glossary",
            "tropes",
            "writing-rules"
        ]
    )
    fun `prints the usage of a command on stdout and exits with 0 on --help`(command: String) {
        assertThat(
            run(command, "--root", work.resolve("missing").toString(), "--help")
        ).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).startsWith("Usage: code-slop $command ")
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `names the options of a repository after the commands that take them`() {
        run("scan-tests", "--help")
        val scan = out.toString()
        out.reset()
        run("tropes", "--help")

        assertThat(scan).contains("--config <file>")
        assertThat(out.toString()).doesNotContain("--config")
    }

    @Test
    fun `names the file and the reason of an error of the file system`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(".claude", "a file where vendor writes a directory\n")
        repository.commit()

        assertThat(run("vendor", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().trim().lines())
            .singleElement()
            .asString()
            .contains(".claude")
            .doesNotContain("Exception")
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
        assertThat(pages).allMatch { (code, page) -> code == CheckResult.EXIT_CLEAN && page.startsWith("Usage:") }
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
        assertThat(run("mutation", "--tool")).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(
            err.toString().lines().filter { it.isNotBlank() }
        ).hasSize(2).allMatch { it.startsWith("code-slop ") }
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
        assertThat(err.toString()).startsWith("code-slop scan-tests:")
    }

    @Test
    fun `fails on a repository with two configuration files, also for the baseline guard`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(".claude/code-slop/code-slop.toml", "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()

        val scan = run("scan-tests", "--root", repository.root.toString())
        val guard = run("scan-tests", "--root", repository.root.toString(), "--check-baseline-against", "HEAD")

        assertThat(listOf(scan, guard)).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .hasSize(2)
            .allMatch { it.startsWith("code-slop scan-tests:") && "code-slop.toml and .claude/code-slop" in it }
    }

    @Test
    fun `runs a check by its name`() {
        val repository = Repository(work)

        assertThat(run("check-markdown", "--root", repository.root.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `checks a message file and prints the violations on stderr`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[commit]\n")
        Files.writeString(work.resolve("message"), "Add a feature\n")

        val code = run("check-commit", "--root", repository.root.toString(), "--message-file", "message")

        assertThat(code).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("commit message:")
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `checks the commits of a range`() {
        val repository = Repository(work)
        repository.write("README.md", "x\n")
        repository.write("code-slop.toml", "[commit]\n")
        repository.commit("Add a feature")

        assertThat(run("check-commit", "--range", "HEAD")).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).startsWith("commit ")
    }

    @Test
    fun `checks a message file and the commits of a range also when a path argument is a folder without files`() {
        val repository = Repository(work)
        repository.write("README.md", "x\n")
        repository.write("code-slop.toml", "[commit]\n")
        repository.commit("Add a feature")
        Files.writeString(work.resolve("message"), "Add a feature\n")
        Files.createDirectories(work.resolve("empty"))
        val root = repository.root.toString()

        val messageFile = run("check-commit", "--root", root, "--message-file", "message", "empty")
        val range = run("check-commit", "--root", root, "--range", "HEAD", "empty")

        assertThat(listOf(messageFile, range))
            .containsExactly(CheckResult.EXIT_VIOLATIONS, CheckResult.EXIT_VIOLATIONS)
    }

    @Test
    fun `prints a check that cannot run on stderr with exit code 1`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[commit]\n")

        val code = run("check-commit", "--root", repository.root.toString(), "--message-file", "missing")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).isNotBlank()
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `ignores a hook event that is no JSON`() {
        assertThat(run("hook", input = "no json")).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString() + err.toString()).isEmpty()
    }

    @Test
    fun `prints the findings of a hook event on stderr`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(sleepyTest, sleepy)
        val event = Events.text("claude", "post-tool-use-edit", repository.root, file = sleepyTest)

        val code = run("hook", "--root", "repo", input = event)

        assertThat(code).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("$sleepyTest:6: [fixed-sleep]")
        assertThat(out.toString()).isEmpty()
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
        assertThat(err.toString()).contains("a_test.go:3: [undiscovered-test]")
    }

    @Test
    fun `a check, the scan, and the writing report read the files below a folder, and a folder without files passes`() {
        val repository = Repository(work)
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"kotlin\"]\n")
        repository.write("src/main/kotlin/A.kt", "// Utilizes the cache.\nfun f(x: Int) = x + 1\n")
        repository.write(sleepyTest, sleepy)
        Files.createDirectories(work.resolve("empty"))
        val root = repository.root.toString()

        val comments = run("check-comments", "--root", root, "src/main")
        val scan = run("scan-tests", "--root", root, "src/test")
        val writing = run("writing", "--kinds", "comment", "src", dir = repository.root)
        val empty = run("check-comments", "--root", root, "empty")

        assertThat(listOf(comments, scan, writing, empty))
            .containsExactly(
                CheckResult.EXIT_VIOLATIONS,
                CheckResult.EXIT_VIOLATIONS,
                CheckResult.EXIT_CLEAN,
                CheckResult.EXIT_CLEAN
            )
        assertThat(err.toString()).contains("src/main/kotlin/A.kt:1:", "$sleepyTest:6: [fixed-sleep]")
        assertThat(out.toString()).contains("src/main/kotlin/A.kt:1: ").contains("no-inflated-verbs")
    }

    @Test
    fun `takes the worktree of the working directory as the root`() {
        val repository = Repository(work)
        repository.write("a_test.go", "package a\n\nfunc Testa(t *testing.T) {\n}\n")
        val sub = Files.createDirectories(work.resolve("sub"))

        assertThat(run("scan-tests", dir = sub)).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).contains("a_test.go:3: [undiscovered-test]")
    }

    @Test
    fun `reads the configuration that the option names`() {
        val repository = Repository(work)
        repository.write("a_test.go", "package a\n\nfunc Testa(t *testing.T) {\n}\n")
        repository.write(
            "config/slop.toml",
            "[tests.rules.undiscovered-test]\nenabled = false\nreason = \"an old test\"\n"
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

        repository.write("code-slop.toml", "[vendor]\nregistrations = []\n")
        val before = run("vendor", "--check", "--root", root)
        val write = run("vendor", "--root", root)
        val after = run("vendor", "--check", "--root", root)

        assertThat(listOf(before, write, after))
            .containsExactly(CheckResult.EXIT_VIOLATIONS, CheckResult.EXIT_CLEAN, CheckResult.EXIT_CLEAN)
        assertThat(
            repository.root
                .resolve(".claude/code-slop/vendor.tsv")
                .readText()
                .lines()
                .first()
        ).contains(" $version ")
        assertThat(out.toString()).isNotBlank()
    }

    @Test
    fun `summarizes the report of a mutation tool`() {
        val report = Path.of(CliTest::class.java.getResource("/mutation/pit/mutations.xml")!!.toURI())

        assertThat(run("mutation", "--tool", "pit", report.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).contains("a/b/Price.kt:14", "a.b.PriceTest.[method:prints()]")
    }

    @Test
    fun `fails on an unknown mutation tool and without exactly one report`() {
        val codes =
            listOf(
                run("mutation", "--tool", "nonsense", "report.xml"),
                run("mutation", "report.xml"),
                run("mutation", "--tool", "pit"),
                run("mutation", "--tool", "pit", "a.xml", "b.xml")
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(out.toString()).isEmpty()
        assertThat(err.toString().lines().first()).contains("pit", "stryker", "gremlins", "shell-sampler")
    }

    @Test
    fun `passes the catalog check of this checkout`() {
        val checkout = Path.of(System.getProperty("user.dir")).parent.toString()

        assertThat(run("catalog", "--check", "--root", checkout)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(err.toString()).isEmpty()
    }

    @Test
    fun `writes the documents of the catalog and reports a layer that names an unknown rule`() {
        Files.createDirectories(work.resolve("plugins/code-slop/rules"))
        Files.writeString(
            work.resolve("plugins/code-slop/rules/tests.toml"),
            "[[rule]]\nid = \"asserts-only-own-setup\"\ntitle = \"One\"\n"
        )

        val write = run("catalog", "--write-docs", "--root", work.toString())
        val check = run("catalog", "--check", "--root", work.toString())

        assertThat(write).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(work.resolve("docs/catalog/tests.md")).content().contains("asserts-only-own-setup")
        assertThat(work.resolve("docs/catalog/profiles.md")).isRegularFile()
        assertThat(check).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(err.toString()).doesNotContain("docs/catalog/")
    }

    @Test
    fun `names the file of an I-O error in one line with exit code 1, and reads a text file as stdin`() {
        Files.write(work.resolve("latin1.md"), byteArrayOf(0x43, 0x61, 0x66, 0xE9.toByte(), 0x0A))

        val codes =
            listOf(
                run("check-markdown", "--root", work.resolve("missing").toString()),
                run("scan-tests", "--root", work.toString(), "--config", "missing.toml"),
                run("check-text", "--kind", "post", "--root", work.toString(), "missing.md")
            )
        val latin1 = run("check-text", "--kind", "post", "--root", work.toString(), "latin1.md")

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(latin1).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .hasSize(3)
            .allMatch { it.startsWith("code-slop ") && "missing" in it }
    }

    @Test
    fun `a check refuses an unknown option and a named file that does not exist`() {
        val root = Repository(work).root.toString()

        val codes =
            listOf(
                run("check-markdown", "--fixx", "--root", root),
                run("check-markdown", "--root", root, "nosuch.md"),
                run("check-comments", "--root", root, "nosuch.kt")
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("--fixx", "nosuch.md", "nosuch.kt")
    }

    private companion object {
        val COMMAND = Regex("""^ {2}[a-z][a-z-]+ .*""")
        const val COMMANDS = 16
    }
}
