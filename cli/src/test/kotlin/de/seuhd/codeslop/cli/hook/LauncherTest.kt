package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The POSIX launcher of the plugin, which filters the events before it starts the JVM. */
class LauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path
            .of(
                System.getProperty("user.dir")
            ).parent
            .resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    private fun run(event: String): Pair<Int, String> {
        val repository = Repository(work.resolve("repo"))
        val copy = repository.root.resolve(".claude/hooks/code-slop-hook.sh")
        Files.createDirectories(copy.parent)
        Files.copy(launcher, copy)
        val process = ProcessBuilder("sh", copy.toString()).redirectErrorStream(true)
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
        val started = process.start()
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
        return started.exitValue() to output
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"ls -la"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/image.png"}}"""
        ]
    )
    fun `skips an event that no check needs without a word`(event: String) {
        assertThat(run(event)).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"git commit -m x"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/ATest.kt"}}""",
            """{"hook_event_name":"Stop","stop_hook_active":false}""",
            """{"hook_event_name":"UserPromptSubmit","prompt":"Fix the parser"}"""
        ]
    )
    fun `names the missing jar and exits with 0 for an event that a check needs`(event: String) {
        val (code, output) = run(event)

        assertThat(code).isEqualTo(0)
        assertThat(output).startsWith("code-slop:")
    }

    private companion object {
        const val TIMEOUT = 30L
    }
}
