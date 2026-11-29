package de.seuhd.codeslop.cli.mutation

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The shell sampler `mutation-run.sh`, with a test command that prints the TAP of bats. */
class MutationRunTest {
    @TempDir
    lateinit var work: Path

    private val script =
        Path.of(System.getProperty("user.dir")).parent.resolve(
            "plugins/code-slop/mutation/shell-sampler/mutation-run.sh"
        )

    private fun run(
        extraTap: String,
        indent: String = "    ",
        mutant: String = "    printf 'not ok 1 works\\n# (in test file tests/a.bats, line 2)\\n'\n",
        command: String = "run-tests.sh",
        source: String = "check() {\n${indent}if [[ -n \$1 ]]; then echo set; fi\n}\n"
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repository"))
        repository.write("lib/a.sh", source)
        repository.commit()
        val tests = work.resolve("run-tests.sh")
        Files.writeString(
            tests,
            "#!/bin/sh\nif grep -q -- '-z' \"\$1/lib/a.sh\"; then\n${mutant}else\n" +
                "    echo 'ok 1 works'\n    echo 'ok 2 works'\nfi\n$extraTap"
        )
        tests.toFile().setExecutable(true)
        val arguments = listOf(repository.root.toString(), "out", "1", work.resolve(command).toString(), "lib/a.sh")
        val process =
            ProcessBuilder(listOf("bash", script.toString()) + arguments)
                .directory(work.toFile())
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS)) { output }
        return process.exitValue() to output
    }

    @Test
    fun `records the file of each killing test`() {
        val (exit, _) = run("")

        assertThat(exit).isZero()
        assertThat(Files.readAllLines(work.resolve("out/results.tsv")).map { it.split('\t').last() })
            .containsExactly("tests/a.bats: works")
    }

    @Test
    fun `keeps the killing tests in the last of six fields when a tab indents the mutated line`() {
        val (exit, _) = run("", indent = "\t")

        val row = Files.readAllLines(work.resolve("out/results.tsv")).single().split('\t')

        assertThat(exit).isZero()
        assertThat(row).hasSize(RESULT_FIELDS)
        assertThat(row.last()).isEqualTo("tests/a.bats: works")
    }

    @Test
    fun `stops without results when the test command runs no test without a mutant`() {
        val (exit, _) = run("", command = "no-such-runner.sh")

        assertThat(exit).isEqualTo(1)
        assertThat(work.resolve("out/results.tsv")).doesNotExist()
    }

    @Test
    fun `records a mutant as invalid when its run reports no test`() {
        val (exit, _) = run("", mutant = "    exit 0\n")

        val row = Files.readAllLines(work.resolve("out/results.tsv")).single().split('\t')

        assertThat(exit).isZero()
        assertThat(row[STATUS]).isEqualTo("invalid")
    }

    @Test
    fun `refuses to run when a test fails without a mutant`() {
        val (exit, output) = run("echo 'not ok 3 the clock is flaky'\n")

        assertThat(exit).isEqualTo(1)
        assertThat(output).contains("the clock is flaky")
        assertThat(work.resolve("out/results.tsv")).doesNotExist()
    }

    @Test
    fun `mutates the POSIX test and the guard of any command but true`() {
        val source =
            "check() {\n    [ -n \"\$1\" ] || exit 1\n    run || fail \"the run failed\"\n    cleanup || true\n}\n"

        val (exit, _) = run("", source = source)

        val rows = Files.readAllLines(work.resolve("out/results.tsv")).map { it.split('\t') }
        assertThat(exit).isZero()
        assertThat(rows.map { Triple(it[LINE], it[OPERATOR], it[MUTATED]) }).containsExactly(
            Triple("2", "guard", "[ -n \"\$1\" ] || : exit 1"),
            Triple("2", "nz", "[ -z \"\$1\" ] || exit 1"),
            Triple("3", "guard", "run || : fail \"the run failed\"")
        )
    }

    private companion object {
        const val LINE = 1
        const val OPERATOR = 2
        const val MUTATED = 4
        const val TIMEOUT = 120L
        const val RESULT_FIELDS = 6
        const val STATUS = 3
    }
}
