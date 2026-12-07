package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The hook files of Claude Code and Codex, in the plugin and in the copies that this repository uses. Each hook reads
 * its event from a file. A hook may exit before it reads the event, as the command of Codex does outside a repository,
 * and a write of the event into the pipe of a process that has ended fails.
 */
class ClientHooksTest {
    private val repository: Path = Path.of(System.getProperty("user.dir")).parent

    @TempDir
    lateinit var outside: Path

    private data class Group(
        val matcher: String,
        val commands: List<String>
    )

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

    private fun session(command: String): Boolean = command.endsWith("--session")

    private fun matchers(path: String): Map<String, List<String>> =
        hooks(path).mapValues { (_, groups) -> groups.map { it.matcher } }

    private fun run(
        command: String,
        dir: Path,
        event: String,
        environment: Map<String, String> = emptyMap()
    ): Pair<Int, String> {
        val input = Files.writeString(Files.createTempFile(outside, "event", ".json"), event)
        val process = ProcessBuilder("sh", "-c", command).directory(dir.toFile()).redirectErrorStream(true)
        process.environment().putAll(environment)
        val started = process.redirectInput(input.toFile()).start()
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS)) { "the hook did not end: $command" }
        return started.exitValue() to output
    }

    private fun codexCalls(
        path: String,
        cwd: Path
    ): List<Pair<String, String>> =
        hooks(path).flatMap { (event, groups) ->
            groups.flatMap { it.commands }.map { command ->
                command to Events.text("codex", CODEX_EVENTS.getValue(event), cwd)
            }
        }

    private fun handlers(path: String): Map<String, List<Map<*, *>>> {
        val hooks = (Json.parse(repository.resolve(path).toFile().readText()) as Map<*, *>)["hooks"] as Map<*, *>
        return hooks.entries.associate { (event, groups) ->
            event.toString() to
                (groups as List<*>).flatMap { ((it as Map<*, *>)["hooks"] as List<*>).map { h -> h as Map<*, *> } }
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        val CODEX_EVENTS =
            mapOf(
                "UserPromptSubmit" to "user-prompt-submit",
                "PreToolUse" to "pre-tool-use-bash",
                "PostToolUse" to "post-tool-use-bash",
                "SubagentStop" to "subagent-stop",
                "Stop" to "stop"
            )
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
    fun `lets Claude Code start the hook before every shell call, edit, and subagent, which the launcher filters`(
        path: String
    ) {
        val handlers = handlers(path).getValue("PreToolUse")
        val groups = hooks(path).getValue("PreToolUse").filter { group -> group.commands.none(::session) }
        val tools = groups.flatMap { it.matcher.split('|') }

        assertThat(tools).containsExactlyInAnyOrder(
            "Bash",
            "Agent",
            "SendMessage",
            "SubagentHandback",
            "Edit",
            "Write",
            "MultiEdit"
        )
        assertThat(handlers).allMatch { "if" !in it.keys }
        assertThat(matchers(path).getValue("PostToolUse").flatMap { it.split('|') }).contains("Bash", "Agent")
        assertThat(handlers(path)).containsKey("SubagentStop")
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
        assertThat(commands).allMatch { it.endsWith("--session") && $$"${CLAUDE_PLUGIN_ROOT}" in it }
    }

    @Test
    fun `runs the parts of the session in this repository, which does not install the plugin`() {
        val groups =
            hooks(".claude/settings.json").mapValues { (_, groups) ->
                groups.filter { group -> group.commands.any(::session) }.flatMap { it.matcher.split('|') }
            }

        assertThat(groups.filterValues { it.isNotEmpty() }).containsOnlyKeys("UserPromptSubmit", "PreToolUse", "Stop")
        assertThat(groups.getValue("PreToolUse")).containsExactly("SubagentHandback")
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

        val environment =
            mapOf(
                "CLAUDE_PLUGIN_ROOT" to repository.resolve("plugins/code-slop").toString(),
                "CLAUDE_PROJECT_DIR" to project.toString()
            )

        val results = events.map { event -> run(command, project, event, environment) }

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
        val calls = codexCalls(path, outside)

        val results = calls.map { (command, event) -> run(command, outside, event) }

        assertThat(results).isNotEmpty.containsOnly(0 to "")
    }

    @ParameterizedTest
    @CsvSource(
        "plugins/code-slop/hooks/codex-hooks.json, .claude/hooks/code-slop-hook.sh",
        ".codex/hooks.json, plugins/code-slop/hooks/code-slop-hook.sh"
    )
    fun `lets Codex pass the event to the launcher of the repository`(
        path: String,
        launcher: String
    ) {
        val project = Repository(outside.resolve("project"))
        project.write(launcher, "cat\n")
        val calls = codexCalls(path, project.root)

        val results = calls.map { (command, event) -> run(command, project.root, event) }

        assertThat(results).isNotEmpty.containsExactlyElementsOf(calls.map { (_, event) -> 0 to event })
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex run the hook at the start of a turn`(path: String) {
        assertThat(matchers(path).keys).contains("UserPromptSubmit", "PostToolUse", "Stop")
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex run the hook before a shell command and a patch, which the guard of a push reads`(path: String) {
        assertThat(matchers(path).getValue("PreToolUse")).containsExactlyInAnyOrder("Bash", "apply_patch")
    }
}
