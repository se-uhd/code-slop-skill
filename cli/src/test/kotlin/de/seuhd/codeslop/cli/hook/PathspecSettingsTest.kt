package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Ended
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.lang.management.ManagementFactory
import java.nio.file.Path

/**
 * Commands in a JVM of its own whose environment sets a global pathspec setting of Git that Git refuses together with
 * the literal one of the CLI, or that `git check-ignore` refuses. The JVM runs with the JaCoCo agent of the test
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
    fun `check-files keeps the findings on the changed lines under another pathspec setting`(variable: String) {
        val repository = Repository(work.resolve("repo"))
        repository.write(TEST, sleepy(10))
        repository.commit()
        repository.write(TEST, sleepy(10, 20))

        val ended = run(repository, variable, "check-files", TEST)

        assertThat(ended.code).describedAs(ended.output).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(ended.output).contains("$TEST:10: [fixed-wait]").doesNotContain("$TEST:6:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["GIT_GLOB_PATHSPECS", "GIT_NOGLOB_PATHSPECS", "GIT_ICASE_PATHSPECS"])
    fun `install-vendored-copy notes the copies that Git ignores under another pathspec setting`(variable: String) {
        val repository = Repository(work.resolve("repo"))
        repository.write(".gitignore", "${InstallLayout.PLUGIN_DIR}/hooks/\n")
        repository.write("code-slop.toml", "[install]\n${InstallLayout.TOML}")
        repository.commit()

        val ended = run(repository, variable, "install-vendored-copy")

        assertThat(ended.code).describedAs(ended.output).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(ended.output.lines().filter { "[ignored-copy]" in it })
            .singleElement()
            .asString()
            .startsWith("${InstallLayout.PLUGIN_DIR}/hooks/")
            .contains(".gitignore:1:")
    }

    private fun run(
        repository: Repository,
        variable: String,
        vararg args: String
    ): Ended {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command =
            buildList {
                add(java)
                addAll(coverageAgent)
                addAll(listOf("-cp", System.getProperty("java.class.path"), "de.seuhd.codeslop.cli.MainKt"))
                addAll(args)
            }
        return ProcessBuilder(command)
            .directory(repository.root.toFile())
            .redirectErrorStream(true)
            .apply { environment()[variable] = "1" }
            .finish(TIMEOUT)
    }

    private companion object {
        const val TEST = "src/test/kotlin/SleepyTest.kt"
        const val TIMEOUT = 60L
    }
}
