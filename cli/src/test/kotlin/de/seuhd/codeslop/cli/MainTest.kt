package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.javaProcess
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * The entry point of the jar, which exits the JVM with the exit code of the command. The command runs in a JVM with the
 * JaCoCo agent of the test JVM in its working directory, so that the coverage report includes it.
 */
class MainTest {
    private val coverageAgent =
        ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-javaagent:") && "jacoco" in it }

    private fun exitCode(command: String): Int {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val classpath = System.getProperty("java.class.path")
        return ProcessBuilder(
            buildList {
                addAll(listOf(java))
                addAll(coverageAgent)
                addAll(listOf("-cp", classpath, "de.seuhd.codeslop.cli.MainKt", command))
            }
        ).redirectErrorStream(true)
            .finish(TIMEOUT)
            .code
    }

    @ParameterizedTest
    @CsvSource("--version, ${CheckResult.EXIT_CLEAN}", "nonsense, ${CheckResult.EXIT_FAILURE}")
    fun `ends the JVM with the exit code of the command`(
        command: String,
        expected: Int
    ) {
        assertThat(exitCode(command)).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(ints = [20_000, 200_000])
    fun `ends a scan with exit code 2 when the memory does not hold the syntax tree of a shell file`(
        commands: Int,
        @TempDir root: Path
    ) {
        Files.writeString(root.resolve("long.bats"), "run true\n".repeat(commands))
        val scan =
            coverageAgent + listOf("-Xmx96m", "de.seuhd.codeslop.cli.MainKt", "scan-tests", "--root", root.toString())

        val ended = javaProcess(scan).finish(TIMEOUT)

        assertThat(ended.code).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(ended.error).contains("[internal-error]", "long.bats")
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}
