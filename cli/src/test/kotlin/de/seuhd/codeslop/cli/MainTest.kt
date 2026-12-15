package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.lang.management.ManagementFactory
import java.nio.file.Path
import java.util.concurrent.TimeUnit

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
        val process =
            ProcessBuilder(
                buildList {
                    addAll(listOf(java))
                    addAll(coverageAgent)
                    addAll(listOf("-cp", classpath, "de.seuhd.codeslop.cli.MainKt", command))
                }
            ).redirectErrorStream(true)
                .start()
        process.outputStream.close()
        process.inputStream.readAllBytes()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS)) { "the JVM did not end" }
        return process.exitValue()
    }

    @ParameterizedTest
    @CsvSource("--version, ${CheckResult.EXIT_CLEAN}", "nonsense, ${CheckResult.EXIT_FAILURE}")
    fun `ends the JVM with the exit code of the command`(
        command: String,
        expected: Int
    ) {
        assertThat(exitCode(command)).isEqualTo(expected)
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}
