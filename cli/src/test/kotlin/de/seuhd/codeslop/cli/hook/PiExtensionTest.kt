package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * The pi extension, run by Node through `src/test/resources/pi/harness.mjs` against a fake launcher that records the
 * events that it gets.
 */
class PiExtensionTest {
    @TempDir
    lateinit var work: Path

    private val repository: Path = Path.of(System.getProperty("user.dir")).parent
    private val extension: Path = repository.resolve("plugins/code-slop/hooks/pi-extension.ts")

    /** What the handlers returned, one map per step, and the events that the launcher got. */
    private data class Run(
        val results: List<Map<*, *>>,
        val events: List<Map<*, *>>
    )

    private fun run(
        vararg steps: String,
        stop: String? = null,
        environment: Map<String, String> = emptyMap()
    ): Run {
        val copy = Files.copy(extension, work.resolve("code-slop.ts"))
        val harness = copy(work, "harness.mjs")
        val launcher = copy(work, "fake-launcher.sh")
        val log = work.resolve("events.log")
        val stepsFile = Files.writeString(work.resolve("steps.json"), steps.joinToString(",", "[", "]"))
        val process = ProcessBuilder(node, harness.toString(), copy.toString(), work.toString(), stepsFile.toString())
        process.environment().putAll(
            mapOf("CODE_SLOP_HOOK" to launcher.toString(), "FAKE_LOG" to log.toString()) + environment
        )
        stop?.let { process.environment()["FAKE_STOP"] = Files.writeString(work.resolve("stop.json"), it).toString() }
        val started = process.redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS) && started.exitValue() == 0) { "harness failed: $output" }
        val events = if (Files.exists(log)) Files.readAllLines(log) else emptyList()
        return Run(output.lines().filter { it.isNotBlank() }.map(::parse), events.map(::parse))
    }

    private fun parse(line: String): Map<*, *> = Json.parse(line) as Map<*, *>

    private fun copy(
        dir: Path,
        name: String
    ): Path {
        val target = dir.resolve(name)
        PiExtensionTest::class.java.getResourceAsStream("/pi/$name")!!.use { Files.copy(it, target) }
        return target
    }

    private fun toolResult(tool: String = "edit") =
        """{"on":"tool_result","event":{"toolName":"$tool","input":{"path":"a.kt"},"content":[],"isError":false}}"""

    @Test
    fun `passes the session to the launcher with each tool call`() {
        val events = run(toolResult()).events

        assertThat(events.single()["session_id"]).isEqualTo("pi-1")
        assertThat(events.single()["tool_name"]).isEqualTo("edit")
    }

    @Test
    fun `tells the launcher when the user starts a turn`() {
        val events = run("""{"on":"input","event":{"text":"Fix it","source":"interactive"}}""").events

        assertThat(events.single()["hook_event_name"]).isEqualTo("UserPromptSubmit")
        assertThat(events.single()["session_id"]).isEqualTo("pi-1")
    }

    @Test
    fun `keeps stop_hook_active until the user sends input, also when another extension continues the run`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val block = """{"decision":"block","reason":"fix the test"}"""
        val steps =
            listOf(
                settle,
                settle,
                """{"on":"input","event":{"text":"go on","source":"extension"}}""",
                settle,
                """{"on":"input","event":{"text":"next","source":"interactive"}}""",
                settle
            )

        val events = run(*steps.toTypedArray(), stop = "$block\n\n\n\n").events

        assertThat(events.filter { it["hook_event_name"] == "Stop" }.map { it["stop_hook_active"] })
            .containsExactly(false, true, true, false)
    }

    @Test
    fun `gives up on a launcher that runs longer than the timeout`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val started = System.nanoTime()

        val results =
            run(
                settle,
                environment = mapOf("FAKE_SLEEP" to "10", "CODE_SLOP_HOOK_TIMEOUT_MS" to "500")
            ).results

        assertThat(results.single()["result"]).isNull()
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(SLOW))
    }

    @Test
    fun `runs the launcher when only git is on the PATH, as Git for Windows sets it`() {
        val gitOnly = Files.createDirectories(work.resolve("git-only"))
        Files.createSymbolicLink(gitOnly.resolve("git"), Path.of(Git.executable))

        val events = run(toolResult(), environment = mapOf("PATH" to gitOnly.toString())).events

        assertThat(events).hasSize(1)
    }

    @Test
    fun `passes a call of the powershell tool to the launcher`() {
        val events = run(toolResult("powershell")).events

        assertThat(events.single()["tool_name"]).isEqualTo("powershell")
    }

    @Test
    fun `is the extension that this repository loads`() {
        assertThat(repository.resolve(".pi/extensions/code-slop.ts")).hasSameTextualContentAs(extension)
    }

    /** The git of the PATH of the build. */
    private object Git {
        val executable: String by lazy {
            System
                .getenv("PATH")
                .orEmpty()
                .split(File.pathSeparator)
                .map { Path.of(it, "git") }
                .first { Files.isExecutable(it) }
                .toString()
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        const val SLOW = 6L

        /** Node from the PATH, or from the install directory of mise, where the build of an IDE finds it. */
        val node: String by lazy {
            val onPath =
                System
                    .getenv("PATH")
                    .orEmpty()
                    .split(File.pathSeparator)
                    .map { Path.of(it, "node") }
            val version =
                Regex("""^node = '([^']+)'""", RegexOption.MULTILINE)
                    .find(
                        Path
                            .of(System.getProperty("user.dir"))
                            .parent
                            .resolve("mise.toml")
                            .toFile()
                            .readText()
                    )?.groupValues
                    ?.get(1)
            val data = System.getenv("MISE_DATA_DIR") ?: "${System.getProperty("user.home")}/.local/share/mise"
            val installed = listOfNotNull(version?.let { Path.of(data, "installs", "node", it, "bin", "node") })
            (onPath + installed).firstOrNull { Files.isExecutable(it) }?.toString()
                ?: error("Node is missing. Run mise install.")
        }
    }
}
