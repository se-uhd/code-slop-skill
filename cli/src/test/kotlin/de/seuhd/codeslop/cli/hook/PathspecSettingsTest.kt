package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.lang.management.ManagementFactory
import java.nio.file.Path

/**
 * `check-files` in a JVM of its own whose environment sets a global pathspec setting of Git that Git refuses together
 * with the literal one of the CLI, or that `git check-ignore` refuses. The JVM runs with the JaCoCo agent of the test
 * JVM, as in `MainTest`.
 */
class PathspecSettingsTest {
    @TempDir
    lateinit var work: Path

    private val coverageAgent =
        ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-javaagent:") && "jacoco" in it }

    private fun sleepy(vararg sleeps: Int): String =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n" +
            sleeps.joinToString("") { "    @Test\n    fun t$it() {\n        Thread.sleep($it)\n    }\n" } + "}\n"

    @ParameterizedTest
    @ValueSource(strings = ["GIT_GLOB_PATHSPECS", "GIT_NOGLOB_PATHSPECS", "GIT_ICASE_PATHSPECS"])
    fun `check-files keeps the issues on the changed lines and skips an ignored file under another pathspec setting`(
        variable: String
    ) {
        val repository = Repository(work.resolve("repo"))
        repository.write(".gitignore", "private/\n")
        repository.write(TEST, sleepy(10))
        repository.commit()
        repository.write(TEST, sleepy(10, 20))
        repository.write(IGNORED, sleepy(10))
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command =
            listOf(java) + coverageAgent +
                listOf(
                    "-cp",
                    System.getProperty("java.class.path"),
                    "de.seuhd.codeslop.cli.MainKt",
                    "check-files",
                    TEST,
                    IGNORED
                )
        val ended =
            ProcessBuilder(command)
                .directory(repository.root.toFile())
                .redirectErrorStream(true)
                .apply { environment()[variable] = "1" }
                .finish(TIMEOUT)

        assertThat(ended.code).describedAs(ended.output).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(ended.output).contains("$TEST:10: [fixed-wait]").doesNotContain("$TEST:6:", IGNORED)
    }

    private companion object {
        const val TEST = "src/test/kotlin/SleepyTest.kt"
        const val IGNORED = "private/SleepyTest.kt"
        const val TIMEOUT = 60L
    }
}
