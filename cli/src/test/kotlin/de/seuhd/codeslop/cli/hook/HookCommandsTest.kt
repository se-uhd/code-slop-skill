package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.javaProcess
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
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
    private val bats = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n}\n"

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

    private fun messageOfGit(
        dir: Path,
        vararg args: String
    ): String = checkNotNull(Git.exec(dir, args.toList())).error.lines().first()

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
    fun `check-files exits 0 without a path, and for a file in a folder outside the repository`() {
        val outside = Files.createDirectories(work.resolve("outside"))
        val file = Files.writeString(outside.resolve("SleepyTest.kt"), sleepy(10))

        val results = listOf(run("check-files"), run("check-files", file.toString()))

        assertThat(results).containsOnly(CheckResult.EXIT_CLEAN to "")
    }

    // ADR-017 a call of each command for the hooks, with an input that the command refuses or checks
    private fun calls(): List<List<String>> =
        listOf(
            listOf("record-changed-files", "--session", "s-1"),
            listOf("check-files", test),
            listOf("check-changed-files", "--session", "s-1"),
            listOf("check-shell-command"),
            listOf("check-git-directory-paths", ".git/code-slop/x")
        )

    @Test
    fun `every command gives one row with the message of Git and exit code 2 outside a repository`() {
        val outside = Files.createDirectories(work.resolve("outside"))
        Files.createDirectories(outside.resolve(test).parent)
        Files.writeString(outside.resolve(test), sleepy(10))
        val message = messageOfGit(outside, "rev-parse", "--show-toplevel")

        val results = calls().map { run(*it.toTypedArray(), input = "git push --no-verify\n", dir = outside) }

        assertThat(calls().map { it.first() })
            .containsExactlyInAnyOrderElementsOf(HookCommands.COMMANDS.map { it.name })
        assertThat(results).allSatisfy { [code, err] ->
            assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
            assertThat(OutputRows.placesAndKinds(err)).containsExactly("code-slop" to "failed-git-call")
            assertThat(err).contains(message)
        }
        assertThat(outside.resolve(".git")).doesNotExist()
    }

    @Test
    fun `every command gives one row and exit code 2 where the HEAD file of the repository is damaged`() {
        required()
        repository.write(test, sleepy(10))
        repository.write(".git/HEAD", "damaged\n")

        val results = calls().map { run(*it.toTypedArray(), input = "git push --no-verify\n") }

        assertThat(results.map { it.first }).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(results.map { OutputRows.placesAndKinds(it.second) })
            .containsOnly(listOf("code-slop" to "failed-git-call"))
    }

    @ParameterizedTest
    @CsvSource("'', Git did not start", "exit 3, exit code 3")
    fun `check-files gives one row and exit code 2 where Git is missing or fails without a message`(
        script: String,
        reason: String
    ) {
        repository.write(test, sleepy(10))
        val bin = Files.createDirectories(work.resolve("bin"))
        if (script.isNotEmpty()) {
            Files.writeString(bin.resolve("git"), "#!/bin/sh\n$script\n").toFile().setExecutable(true)
        }
        val command = listOf("de.seuhd.codeslop.cli.MainKt", "check-files", test)

        val ended =
            javaProcess(command)
                .directory(repository.root.toFile())
                .apply { environment()["PATH"] = bin.toString() }
                .finish(TIMEOUT)

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(ended.error)).containsExactly("code-slop" to "failed-git-call")
        assertThat(ended.error).contains(reason)
    }

    @Test
    fun `check-changed-files gives a row for each list of files that Git cannot read, and exit code 2`() {
        repository.write(test, sleepy())
        repository.commit()
        repository.write(test, sleepy(10))
        repository.write(".git/index", "damaged\n")
        val message = messageOfGit(repository.root, "ls-files", "--others")

        val [code, err] = run("check-changed-files", "--session", "s-1")

        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err))
            .containsExactly("code-slop" to "failed-git-call", "code-slop" to "failed-git-call")
        assertThat(err.lines().filter { message in it }).hasSize(2)
    }

    @Test
    fun `check-changed-files still checks the untracked files where the branch of HEAD is damaged`() {
        val untracked = "src/test/kotlin/OtherTest.kt"
        repository.write(test, sleepy())
        repository.commit()
        repository.write(test, sleepy(10))
        repository.write(".git/refs/heads/main", "")

        val changed = run("check-changed-files")
        repository.write(untracked, sleepy(10))
        val both = run("check-changed-files")

        assertThat(changed.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(changed.second))
            .containsExactly("code-slop" to "unreadable-configuration-file", "code-slop" to "failed-git-call")
        assertThat(both.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(both.second))
            .contains("code-slop" to "blocking-issues", "$untracked:6" to "fixed-wait")
            .containsOnlyOnce("code-slop" to "failed-git-call")
    }

    @Test
    fun `check-changed-files checks only the untracked files, without a failure, in a repository without a commit`() {
        val untracked = "src/test/kotlin/OtherTest.kt"
        repository.write(test, sleepy(10))
        repository.git("add", test)

        val staged = run("check-changed-files")
        repository.write(untracked, sleepy(10))
        val [code, err] = run("check-changed-files")

        assertThat(staged).isEqualTo(CheckResult.EXIT_CLEAN to "")
        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err)).containsExactly(
            "code-slop" to "blocking-issues",
            "$untracked:6" to "fixed-wait",
            null to "suppression-comment-example",
            null to "advice"
        )
    }

    @ParameterizedTest
    @CsvSource(
        "check-files, HEAD:code-slop.toml",
        "check-files, HEAD",
        "check-changed-files, HEAD:code-slop.toml",
        "check-changed-files, HEAD"
    )
    fun `a command that uses the settings gives a row and exit code 2 where Git lacks the file or the commit of HEAD`(
        command: String,
        lost: String
    ) {
        val script = "scripts/a.sh"
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"shell\"]\n[hook]\nstop-texts = true\n")
        repository.commit()
        repository.write(script, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        val args = listOf(command) + listOf(script).filter { command == "check-files" }
        val id = repository.git("rev-parse", lost)

        val readable = run(*args.toTypedArray())
        Files.delete(repository.root.resolve(".git/objects/${id.take(2)}/${id.drop(2)}"))
        val [code, err] = run(*args.toTypedArray())

        assertThat(readable.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(err)).contains("code-slop" to "unreadable-configuration-file")
    }

    @ParameterizedTest
    @ValueSource(strings = ["check-files", "check-changed-files", "scan-commit-tests"])
    fun `a command that uses the settings reads a committed configuration with CRLF, and gives a row for invalid TOML`(
        command: String
    ) {
        val go = "checks/run.go"
        val settings = "[tests]\r\ninclude = [\"checks/*.go\"]\r\n"
        repository.write("code-slop.toml", settings)
        repository.commit()
        repository.write(go, "package checks\n\nfunc TestX(t *testing.T) {\n\ttime.Sleep(1)\n\tt.Fatal()\n}\n")
        if (command == "scan-commit-tests") repository.commit()
        val args =
            when (command) {
                "check-files" -> listOf(command, go)
                "scan-commit-tests" -> listOf(command, "HEAD")
                else -> listOf(command)
            }

        val read = run(*args.toTypedArray())
        repository.write("code-slop.toml", "$settings$settings")
        repository.commit()
        repository.write(go, "package checks\n")
        if (command == "scan-commit-tests") repository.commit()
        val invalid = run(*args.toTypedArray())

        assertThat(read.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(read.second)).contains("$go:4" to "fixed-wait")
        assertThat(invalid.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(invalid.second)).containsExactly("code-slop" to "invalid-configuration")
    }

    @Test
    fun `the check of the baseline fails when Git cannot read the baseline of HEAD`() {
        val baseline = "code-slop-baseline.csv"
        repository.write(baseline, "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        val id = repository.git("rev-parse", "HEAD:$baseline")
        repository.write(baseline, "rule,file,count\nfixed-wait,$test,9\n")
        Files.delete(repository.root.resolve(".git/objects/${id.take(2)}/${id.drop(2)}"))

        val edited = run("check-files", baseline)
        val other = run("check-files", "README.md")
        val turn = run("check-changed-files")

        assertThat(edited.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(OutputRows.placesAndKinds(edited.second)).containsExactly(null to "failed-check")
        assertThat(other).isEqualTo(CheckResult.EXIT_CLEAN to "")
        assertThat(turn.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(turn.second)).contains(null to "failed-check")
    }

    @Test
    fun `every command refuses an unknown flag and a command without paths refuses an argument, with exit code 2`() {
        required()
        val calls =
            listOf(
                listOf("record-changed-files", "--session", "s-1", "--bogus"),
                listOf("record-changed-files", "--session", "s-1", "extra"),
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
    fun `check-shell-command refuses a push without the hook where the branch of HEAD is damaged`() {
        required()
        repository.write(".git/refs/heads/main", "")

        val [code, err] = run("check-shell-command", input = "git push --no-verify origin main\n")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(err)).containsExactly(null to "no-verify-option")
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

    private val disabled =
        "import org.junit.jupiter.api.Disabled\n" + sleepy(10).replace("@Test\n", "@Test\n    @Disabled\n")

    private fun endTurn(text: String): Pair<Int, List<Pair<String?, String>>> {
        repository.write(test, text)
        val [code, err] = run("check-changed-files", "--session", "s-1")
        return code to OutputRows.placesAndKinds(err)
    }

    @Test
    fun `check-changed-files blocks again after the fix of one of two equal findings, and not without a fix`() {
        repository.write(test, sleepy())
        repository.commit()

        val first = endTurn(sleepy(10, 20))
        val same = endTurn(sleepy(10, 20))
        val next = endTurn(sleepy(10, 20))
        val fewer = endTurn(sleepy(10))
        val unchanged = endTurn(sleepy(10))

        val [block, end] = CheckResult.EXIT_ISSUES to CheckResult.EXIT_CLEAN
        val codes = listOf(first, same, next, fewer, unchanged).map { it.first }
        assertThat(codes).containsExactly(block, end, block, block, end)
        assertThat(first.second)
            .startsWith("code-slop" to "blocking-issues", "$test:6" to "fixed-wait", "$test:10" to "fixed-wait")
        assertThat(same.second)
            .startsWith("code-slop" to "remaining-issues", "$test:6" to "fixed-wait", "$test:10" to "fixed-wait")
    }

    @Test
    fun `check-changed-files blocks again for a finding that the fix of another one moved, and not for a move alone`() {
        repository.write(test, sleepy())
        repository.commit()

        val first = endTurn(sleepy(10, 20))
        val fixed = endTurn("\n" + sleepy(20))
        val moved = endTurn("\n\n" + sleepy(20))

        assertThat(first.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(fixed.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(fixed.second).startsWith("code-slop" to "blocking-issues", "$test:7" to "fixed-wait")
        assertThat(moved.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(moved.second).startsWith("code-slop" to "remaining-issues", "$test:8" to "fixed-wait")
    }

    @Test
    fun `check-changed-files does not block again for fewer findings when one of them is of another kind`() {
        repository.write(test, sleepy())
        repository.commit()

        val first = endTurn(sleepy(10, 20, 30))
        val other = endTurn(disabled)

        assertThat(first.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(first.second.filter { it.second == "fixed-wait" }.map { it.first })
            .containsExactly("$test:6", "$test:10", "$test:14")
        assertThat(other.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(other.second)
            .startsWith("code-slop" to "remaining-issues", "$test:6" to "neverfail-test", "$test:8" to "fixed-wait")
    }

    @Test
    fun `check-changed-files blocks again for the finding that stays after the fix of one of another kind`() {
        repository.write(test, sleepy())
        repository.commit()

        val first = endTurn(disabled)
        val fixed = endTurn(sleepy(10))

        assertThat(first.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(first.second)
            .startsWith("code-slop" to "blocking-issues", "$test:6" to "neverfail-test", "$test:8" to "fixed-wait")
        assertThat(fixed.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(fixed.second).startsWith("code-slop" to "blocking-issues", "$test:6" to "fixed-wait")
    }

    @Test
    fun `check-changed-files blocks at most as many times in a row as its first block has findings`() {
        repository.write(test, sleepy())
        repository.commit()

        val fixes = listOf(sleepy(10, 20, 30), "\n" + sleepy(20, 30), "\n\n" + sleepy(30), sleepy(30)).map(::endTurn)
        val back = listOf(sleepy(10, 20), sleepy(20), sleepy(10, 20)).map(::endTurn)

        val [block, end] = CheckResult.EXIT_ISSUES to CheckResult.EXIT_CLEAN
        assertThat(fixes.map { it.first }).containsExactly(block, block, block, end)
        assertThat(back.map { it.first }).containsExactly(block, block, end)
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

    @Test
    fun `check-changed-files and scan-commit-tests report a deleted test file and a removed threshold`() {
        repository.write("tests/a.bats", bats)
        repository.write("tests/b.bats", bats)
        repository.write("gradle.properties", "mutationThreshold=90\n")
        repository.commit()
        Files.delete(repository.root.resolve("tests/a.bats"))
        repository.git("rm", "-q", "tests/b.bats")
        repository.write("gradle.properties", "version=1\n")

        val [turn, changed] = run("check-changed-files")
        repository.commit()
        val [scan, committed] = run("scan-commit-tests", "HEAD")

        val expected =
            listOf(
                "gradle.properties" to "lowered-threshold",
                "tests/a.bats" to "deleted-test-file",
                "tests/b.bats" to "deleted-test-file"
            )
        assertThat(listOf(turn, scan)).containsOnly(CheckResult.EXIT_ISSUES)
        assertThat(OutputRows.placesAndKinds(changed))
            .containsExactlyElementsOf(listOf("code-slop" to "blocking-issues") + expected)
        assertThat(OutputRows.placesAndKinds(committed)).containsExactlyElementsOf(expected)
    }

    @Test
    fun `check-changed-files and scan-commit-tests pass a test that moves or goes with its production code`() {
        repository.write("tests/a.bats", bats + bats)
        repository.write("tests/b.bats", bats)
        repository.write("scripts/deploy.sh", "true\n")
        repository.commit()
        repository.write("tests/a.bats", bats)
        repository.write("tests/b.bats", bats + bats)
        val moved = run("check-changed-files")
        repository.commit()
        val movedCommit = run("scan-commit-tests", "HEAD")
        Files.delete(repository.root.resolve("tests/a.bats"))
        Files.delete(repository.root.resolve("scripts/deploy.sh"))

        val removed = run("check-changed-files")
        repository.commit()
        val removedCommit = run("scan-commit-tests", "HEAD")

        assertThat(listOf(moved, movedCommit, removed, removedCommit)).containsOnly(CheckResult.EXIT_CLEAN to "")
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}
