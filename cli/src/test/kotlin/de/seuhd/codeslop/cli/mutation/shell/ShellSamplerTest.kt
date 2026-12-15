package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `mutation --tool shell-sampler --run` and `--targets` in a repository, with a test command that prints bats TAP
 * output. The command fails the test `works` when `lib/a.sh` contains `-z`.
 */
class ShellSamplerTest {
    @TempDir
    lateinit var work: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()
    private lateinit var repository: Repository

    @BeforeEach
    fun repository() {
        repository = Repository(work.resolve("repository"))
        repository.write("lib/a.sh", $$"check() {\n    if [[ -n $1 ]]; then echo set; fi\n}\n")
        repository.write("tests/test_a.sh", "load_script lib/a.sh\n")
        repository.commit()
    }

    private fun runner(
        mutant: String = "    printf 'not ok 1 works\\n# (in test file tests/test_a.sh, line 2)\\n'\n",
        extra: String = ""
    ): String {
        val runner = work.resolve("run-tests.sh")
        Files.writeString(
            runner,
            "#!/bin/sh\nif grep -q -- '-z' lib/a.sh; then\n${mutant}else\n    echo 'ok 1 works'\n" +
                "    echo 'ok 2 works'\nfi\n$extra"
        )
        runner.toFile().setExecutable(true)
        return runner.toString()
    }

    private fun run(vararg args: String): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), repository.root, ByteArrayInputStream(ByteArray(0)))
        return Cli(terminal).run(listOf("mutation", "--tool", "shell-sampler") + args)
    }

    private fun sample(
        command: String = runner(),
        vararg args: String
    ): Int = run("--run", "--tests", command, *args, work.resolve("out/results.tsv").toString())

    private fun rows(): List<List<String>> = Files.readAllLines(work.resolve("out/results.tsv")).map { it.split('\t') }

    @Test
    fun `records each killing test with its file, and the tests of the run without a mutant`() {
        val exit = sample(runner(), "--files", "lib/a.sh")

        assertThat(exit).isZero()
        assertThat(rows()).containsExactly(
            listOf("lib/a.sh", "2", "nz", "killed", $$"if [[ -z $1 ]]; then echo set; fi", "tests/test_a.sh: works")
        )
        assertThat(Files.readAllLines(work.resolve("out/tests.tsv")))
            .containsExactly("tests/test_a.sh\tworks", "tests/test_a.sh\tworks")
        assertThat(out.toString()).contains("Mutants: 1, killed 1")
        assertThat(repository.git("worktree", "list").lines()).hasSize(1)
    }

    @Test
    fun `records a mutant as invalid when its run does not report a test, and as timed out when it runs too long`() {
        sample(runner(mutant = "    exit 0\n"), "--files", "lib/a.sh")
        val invalid = rows().single()[STATUS]
        sample(runner(mutant = "    sleep 20\n"), "--files", "lib/a.sh", "--timeout", "1")
        val timedOut = rows().single()[STATUS]

        assertThat(listOf(invalid, timedOut)).containsExactly("invalid", "timed-out")
    }

    @Test
    fun `refuses to run when a test fails without a mutant, or when the command does not report a test`() {
        val failing = sample(runner(extra = "echo 'not ok 3 the clock is flaky'\n"), "--files", "lib/a.sh")
        val missing = sample(work.resolve("no-such-runner.sh").toString(), "--files", "lib/a.sh")

        assertThat(listOf(failing, missing)).containsOnly(1)
        assertThat(err.toString()).contains("the clock is flaky", "exits with 127")
        assertThat(work.resolve("out/results.tsv")).doesNotExist()
    }

    @Test
    fun `mutates a jq module that a test includes, and records a file without a test as uncovered`() {
        repository.write("lib/m.jq", "def pick: .[] | select(.n <= 2);\n")
        repository.write("lib/b.sh", "b() { return 1; }\n")
        repository.write("tests/test_m.sh", "jq -L lib 'include \"m\"; pick'\n")
        repository.commit()

        sample(runner(), "--files", "lib/m.jq,lib/b.sh")

        assertThat(rows().map { listOf(it[0], it[OPERATOR], it[STATUS]) }).containsExactly(
            listOf("lib/b.sh", "ret", "uncovered"),
            listOf("lib/m.jq", "select", "survived"),
            listOf("lib/m.jq", "boundary", "survived")
        )
    }

    @Test
    fun `chooses the changed scripts outside the tests, and runs over them with --since`() {
        val since = repository.git("rev-parse", "HEAD")
        repository.write("lib/a.sh", $$"check() {\n    [ -n \"$1\" ] || return 1\n}\n")
        repository.write("tests/test_a.sh", "load_script lib/a.sh\n# changed\n")
        repository.write("docs/a.md", "# A\n")
        repository.commit()

        run("--targets", "--since", since, "unused")
        val none = sample(runner(), "--since", "HEAD")

        assertThat(out.toString().lines().first()).isEqualTo("lib/a.sh")
        assertThat(none).isZero()
        assertThat(err.toString()).contains("mutates nothing")
    }

    @Test
    fun `refuses a run without a test command, files, or a script, and targets without a known commit`() {
        val codes =
            listOf(
                run("--run", "--files", "lib/a.sh", "out.tsv"),
                run("--run", "--tests", "true", "out.tsv"),
                sample(runner(), "--files", "docs/none.md"),
                sample(runner(), "--files", "lib/a.sh", "--workers", "0"),
                run("--targets", "unused"),
                run("--targets", "--since", "no-such-commit", "unused")
            )

        assertThat(codes).containsOnly(1)
    }

    @Test
    fun `ends the processes that a run started when it runs too long, and logs each mutant`() {
        val pid = work.resolve("pid")
        val runner = runner(mutant = $$$"    sh -c 'echo $$ > \"$$$pid\"; exec sleep 30' &\n    wait\n")

        sample(runner, "--files", "lib/a.sh", "--timeout", "1")
        val child = ProcessHandle.of(Files.readString(pid).trim().toLong())

        assertThat(rows().single()[STATUS]).isEqualTo("timed-out")
        child.ifPresent { it.onExit().get(ENDED_SECONDS, TimeUnit.SECONDS) }
        assertThat(err.toString().lines()).contains("1/1 lib/a.sh:2 nz timed-out")
    }

    @Test
    fun `runs only the test files of a script, not another script that loads it`() {
        repository.write("lib/b.sh", "load_script lib/a.sh\n")
        repository.commit()

        sample(runner(), "--files", "lib/a.sh")

        assertThat(rows().single()[TESTS]).isEqualTo("tests/test_a.sh: works")
        assertThat(Files.readAllLines(work.resolve("out/tests.tsv"))).allMatch { it.startsWith("tests/test_a.sh\t") }
    }

    private companion object {
        const val OPERATOR = 2
        const val STATUS = 3
        const val TESTS = 5
        const val ENDED_SECONDS = 5L
    }
}
