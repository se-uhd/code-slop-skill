package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The hook files of Claude Code and Codex, in the plugin and in the copies that this repository uses. */
class ClientHooksTest {
    private val repository: Path = Path.of(System.getProperty("user.dir")).parent

    @TempDir
    lateinit var outside: Path

    /** A group of hooks of one event: its matcher, empty without one, and the commands of its hooks. */
    private data class Group(
        val matcher: String,
        val commands: List<String>
    )

    /** The groups of each event of the hook file [path]. */
    private fun hooks(path: String): Map<String, List<Group>> {
        val hooks = (Json.parse(repository.resolve(path).toFile().readText()) as Map<*, *>)["hooks"] as Map<*, *>
        return hooks.entries.associate { (event, groups) ->
            event.toString() to
                (groups as List<*>).map { group ->
                    val values = group as Map<*, *>
                    val commands = (values["hooks"] as List<*>).map { (it as Map<*, *>)["command"].toString() }
                    Group((values["matcher"] ?: "").toString(), commands)
                }
        }
    }

    private fun matchers(path: String): Map<String, List<String>> =
        hooks(path).mapValues { (_, groups) -> groups.map { it.matcher } }

    /** The exit code and the output of [command] in `sh -c` in [dir], with a Stop event on stdin. */
    private fun shell(
        command: String,
        dir: Path
    ): Pair<Int, String> {
        val process = ProcessBuilder("sh", "-c", command).directory(dir.toFile()).redirectErrorStream(true).start()
        process.outputStream.use { it.write("""{"hook_event_name":"Stop"}""".toByteArray()) }
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS)) { "the hook of Codex did not end: $command" }
        return process.exitValue() to output
    }

    /** The handlers of every event of the hook file [path], as their fields. */
    private fun handlers(path: String): Map<String, List<Map<*, *>>> {
        val hooks = (Json.parse(repository.resolve(path).toFile().readText()) as Map<*, *>)["hooks"] as Map<*, *>
        return hooks.entries.associate { (event, groups) ->
            event.toString() to
                (groups as List<*>).flatMap { ((it as Map<*, *>)["hooks"] as List<*>).map { h -> h as Map<*, *> } }
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        val FILES =
            listOf(
                "plugins/code-slop/hooks/claude-settings.json",
                ".claude/settings.json",
                "plugins/code-slop/hooks/codex-hooks.json",
                ".codex/hooks.json",
                "plugins/code-slop/hooks/hooks.json"
            )
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets Claude Code start the hook before a shell call only for a command that posts`(path: String) {
        val conditions = handlers(path).getValue("PreToolUse").map { it["if"] }

        assertThat(matchers(path).getValue("PreToolUse")).containsExactly("Bash")
        assertThat(conditions).containsExactly("Bash(gh pr *)", "Bash(gh issue *)", "Bash(glab *)", "Bash(git push *)")
    }

    @Test
    fun `runs the parts of the session from the hooks of the plugin, and only those`() {
        val path = "plugins/code-slop/hooks/hooks.json"
        val commands = hooks(path).values.flatMap { groups -> groups.flatMap { it.commands } }

        assertThat(
            matchers(path).keys
        ).containsExactlyInAnyOrder("UserPromptSubmit", "PreToolUse", "SubagentStop", "Stop")
        assertThat(matchers(path).getValue("PreToolUse").single().split('|'))
            .containsExactlyInAnyOrder("Agent", "SendMessage", "SubagentHandback")
        assertThat(commands).allMatch { it.endsWith("--session") && "\${CLAUDE_PLUGIN_ROOT}" in it }
    }

    @Test
    fun `lets the hooks of the plugin exit without output in a repository that switches no part on`() {
        val project = outside.resolve("project")
        Repository(project)
        val events =
            listOf(
                """{"hook_event_name":"Stop","last_assistant_message":"x"}""",
                """{"hook_event_name":"UserPromptSubmit"}""",
                """{"hook_event_name":"SubagentStop","last_assistant_message":"x"}""",
                """{"hook_event_name":"PreToolUse","tool_name":"Agent","tool_input":{"prompt":"x"}}"""
            )
        val command =
            hooks("plugins/code-slop/hooks/hooks.json")
                .getValue("Stop")
                .single()
                .commands
                .single()

        val results =
            events.map { event ->
                val process = ProcessBuilder("sh", "-c", command).directory(project.toFile()).redirectErrorStream(true)
                process.environment()["CLAUDE_PLUGIN_ROOT"] = repository.resolve("plugins/code-slop").toString()
                process.environment()["CLAUDE_PROJECT_DIR"] = project.toString()
                val started = process.start()
                started.outputStream.use { it.write(event.toByteArray()) }
                val output = started.inputStream.bufferedReader().readText()
                check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
                started.exitValue() to output
            }

        assertThat(results).containsOnly(0 to "")
    }

    @Test
    fun `lets a call run when a hook times out, because no handler fails closed`() {
        val handlers = FILES.flatMap { path -> handlers(path).values.flatten() }

        assertThat(handlers).isNotEmpty.allMatch { "onFailure" !in it.keys }
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets Claude Code run the hook at the start of a turn and after a failed shell command`(path: String) {
        val matchers = matchers(path)

        assertThat(matchers.keys).contains("UserPromptSubmit", "PostToolUse", "PostToolUseFailure", "Stop")
        assertThat(matchers.getValue("PostToolUseFailure")).anyMatch { Regex(it).matches("Bash") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex skip the hook in a directory outside of a repository`(path: String) {
        val commands = hooks(path).values.flatMap { groups -> groups.flatMap { it.commands } }

        val results = commands.map { command -> shell(command, outside) }

        assertThat(results).isNotEmpty.containsOnly(0 to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex run the hook at the start of a turn`(path: String) {
        assertThat(matchers(path).keys).contains("UserPromptSubmit", "PostToolUse", "Stop")
    }
}
