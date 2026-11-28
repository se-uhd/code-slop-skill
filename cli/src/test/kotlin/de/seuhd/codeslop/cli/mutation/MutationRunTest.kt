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
        indent: String = "    "
    ): Pair<Int, String> {
        val repository = Repository(work.resolve("repository"))
        repository.write("lib/a.sh", "check() {\n${indent}if [[ -n \$1 ]]; then echo set; fi\n}\n")
        repository.commit()
        val tests = work.resolve("run-tests.sh")
        Files.writeString(
            tests,
            "#!/bin/sh\nif grep -q -- '-z' \"\$1/lib/a.sh\"; then\n" +
                "    printf 'not ok 1 works\\n# (in test file tests/a.bats, line 2)\\n'\nelse\n" +
                "    echo 'ok 1 works'\nfi\necho 'ok 2 works'\n$extraTap"
        )
        tests.toFile().setExecutable(true)
        val arguments = listOf(repository.root.toString(), "out", "1", tests.toString(), "lib/a.sh")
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
    fun `refuses to run when a test fails without a mutant`() {
        val (exit, output) = run("echo 'not ok 3 the clock is flaky'\n")

        assertThat(exit).isEqualTo(1)
        assertThat(output).contains("the clock is flaky")
        assertThat(work.resolve("out/results.tsv")).doesNotExist()
    }

    private companion object {
        const val TIMEOUT = 120L
        const val RESULT_FIELDS = 6
    }
}
