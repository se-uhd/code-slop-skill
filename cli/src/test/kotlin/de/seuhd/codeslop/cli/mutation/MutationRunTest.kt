package de.seuhd.codeslop.cli.mutation

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * `mutation-run.sh` of the shell sampler, which starts the sampler in the jar through the runner `code-slop.sh` of the
 * plugin. A `java` stub on the PATH prints its arguments. The test hides the other Java installations from the runner,
 * and a `mise` stub finds neither Java nor a jar.
 */
class MutationRunTest {
    @TempDir
    lateinit var work: Path

    private val script =
        Path.of(System.getProperty("user.dir")).parent.resolve(
            "plugins/code-slop/mutation/shell-sampler/mutation-run.sh"
        )

    private fun run(
        vararg args: String,
        jar: Path = work.resolve("jars")
    ): Pair<Int, List<String>> {
        val bin = Files.createDirectories(work.resolve("bin"))
        stand("java", "printf '%s\\n' \"$@\"")
        stand("mise", "exit 1")
        Files.createDirectories(work.resolve("jars"))
        Files.writeString(work.resolve("jars/code-slop-cli-2026-12.jar"), "")
        val builder =
            ProcessBuilder(listOf("bash", script.toString()) + args)
                .directory(work.toFile())
                .redirectErrorStream(true)
        builder.environment()["PATH"] = "$bin:${System.getenv("PATH")}"
        builder.environment()["CODE_SLOP_JAR"] = jar.toString()
        builder.environment()["HOME"] = work.toString()
        listOf("JAVA_HOME", "MISE_DATA_DIR", "XDG_DATA_HOME", "LOCALAPPDATA").forEach(builder.environment()::remove)
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS)) { output }
        return process.exitValue() to output.lines().dropLastWhile { it.isEmpty() }
    }

    private fun stand(
        name: String,
        body: String
    ) {
        val file = work.resolve("bin/$name")
        Files.writeString(file, "#!/bin/sh\n$body\n")
        file.toFile().setExecutable(true)
    }

    @Test
    fun `runs the sampler of the jar of CODE_SLOP_JAR through the runner over the files as one list`() {
        val (exit, output) = run("repo", "out", "4", "bats --tap", "lib/a.sh", "lib/b.jq")
        val jar = output.indexOf("-jar") + 1

        assertThat(exit).isZero()
        assertThat(Path.of(output[jar]).parent).isEqualTo(work.resolve("jars"))
        assertThat(output.drop(jar + 1)).containsExactly(
            "mutation",
            "--tool",
            "shell-sampler",
            "--run",
            "--root",
            "repo",
            "--workers",
            "4",
            "--tests",
            "bats --tap",
            "--files",
            "lib/a.sh,lib/b.jq",
            "out/results.tsv"
        )
    }

    @Test
    fun `runs the sampler over the changed scripts with --since`() {
        val (_, output) = run("repo", "out", "1", "bats --tap", "--since", "origin/main")

        assertThat(output.takeLast(3)).containsExactly("--since", "origin/main", "out/results.tsv")
    }

    @Test
    fun `stops without a jar, and prints the usage with fewer arguments`() {
        val (missing, note) = run("repo", "out", "1", "bats --tap", "lib/a.sh", jar = work.resolve("none.jar"))
        val (usage, _) = run("repo", "out", "1", "bats --tap")

        assertThat(missing).isEqualTo(1)
        assertThat(note.single()).contains("CODE_SLOP_JAR")
        assertThat(usage).isEqualTo(2)
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}
