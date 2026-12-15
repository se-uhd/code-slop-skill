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
 * The hook configurations of Claude Code and Codex, in the plugin and in the copies that this repository uses. The
 * tests pass each hook its event from a file. A hook may exit before it reads the event, as the Codex command does
 * outside a repository, and writing the event into the pipe of an ended process fails.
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
        val CLAUDE_EVENTS =
            mapOf(
                "UserPromptSubmit" to "user-prompt-submit",
                "PreToolUse" to "pre-tool-use-agent",
                "PostToolUse" to "post-tool-use-bash",
                "PostToolUseFailure" to "post-tool-use-failure-bash",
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
            "PowerShell",
            "Monitor",
            "Agent",
            "SendMessage",
            "SubagentHandback",
            "Edit",
            "Write",
            "MultiEdit",
            "NotebookEdit"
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
    fun `lets the hooks of the plugin exit without output in a repository that does not switch a part on`() {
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
        ".codex/hooks.json, .claude/hooks/code-slop-hook.sh"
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
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets Claude Code pass the event to the launcher of the project in every hook, from any directory`(
        path: String
    ) {
        val project = Repository(outside.resolve("project"))
        project.write(".claude/hooks/code-slop-hook.sh", "#!/bin/sh\ncat\n").toFile().setExecutable(true)
        val commands = hooks(path).values.flatten().flatMap { it.commands }
        val event = Events.text("claude", "pre-tool-use-bash", project.root, command = "ls")
        val environment = mapOf("CLAUDE_PROJECT_DIR" to project.root.toString())

        val results = commands.map { command -> run(command, outside, event, environment) }

        assertThat(results).isNotEmpty.containsOnly(0 to event)
    }

    private fun decision(output: String): String? {
        val parsed = runCatching { Json.parse(output) }.getOrNull() as? Map<*, *>
        return (parsed?.get("hookSpecificOutput") as? Map<*, *>)?.get("permissionDecision") as? String
    }

    // ADR-016 a group before a call that the push guard checks, a shell command or an edit tool
    private fun guards(group: Group): Boolean =
        group.matcher.split('|').any { it.lowercase() in ShellGuard.SHELLS || it.lowercase() in ShellGuard.EDITS }

    // ADR-016 a repository whose checked-out branch lacks the launcher. With guarded, the push guard ran there in an
    // earlier turn and left its state file in the code-slop folder
    private fun withoutLauncher(
        name: String,
        guarded: Boolean
    ): Repository =
        Repository(outside.resolve(name)).apply {
            write("a.txt", "a\n")
            commit()
            if (guarded) write(".git/code-slop/guard", "")
        }

    // ADR-016 the event of a call that the group of client handles, a shell command or an edit
    private fun before(
        client: String,
        group: Group,
        cwd: Path
    ): String {
        val shell = group.matcher.split('|').any { it.lowercase() in ShellGuard.SHELLS }
        val edit = if (client == "codex") "pre-tool-use-apply-patch" else "pre-tool-use-edit"
        val name = if (shell) "pre-tool-use-bash" else edit
        return Events.text(client, name, cwd, file = "a.txt", command = "git push origin main", text = "b")
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets Claude Code ask before a shell command or an edit tool without the launcher, where the guard ran`(
        path: String
    ) {
        val guarded = withoutLauncher("guarded", guarded = true).root
        val plain = withoutLauncher("plain", guarded = false).root
        val groups = hooks(path).getValue("PreToolUse")
        val ask = { root: Path, group: Group ->
            group.commands.map { run(it, root, before("claude", group, root), mapOf("CLAUDE_PROJECT_DIR" to "$root")) }
        }

        val asked = groups.filter(::guards).flatMap { ask(guarded, it) }
        val elsewhere = groups.filter(::guards).flatMap { ask(plain, it) }
        val others = groups.filterNot(::guards).flatMap { ask(guarded, it) }

        assertThat(asked).isNotEmpty.allSatisfy { (code, output) ->
            assertThat(code).isZero()
            assertThat(decision(output)).isEqualTo("ask")
        }
        assertThat(elsewhere).isNotEmpty.containsOnly(0 to "")
        assertThat(others).isNotEmpty.containsOnly(0 to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/claude-settings.json", ".claude/settings.json"])
    fun `lets every other hook of Claude Code exit 0 without output where the launcher is missing`(path: String) {
        val roots = listOf(true, false).map { withoutLauncher(if (it) "guarded" else "plain", guarded = it).root }
        val groups =
            hooks(path).flatMap { (event, groups) ->
                groups.filterNot { event == "PreToolUse" && guards(it) }.map { event to it }
            }

        val results =
            roots.flatMap { root ->
                groups.flatMap { (event, group) ->
                    val call = Events.text("claude", CLAUDE_EVENTS.getValue(event), root, command = "ls")
                    group.commands.map { run(it, root, call, mapOf("CLAUDE_PROJECT_DIR" to "$root")) }
                }
            }

        assertThat(groups.map { it.first }.toSet())
            .containsExactlyInAnyOrderElementsOf(hooks(path).keys)
        assertThat(results).isNotEmpty.containsOnly(0 to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["plugins/code-slop/hooks/codex-hooks.json", ".codex/hooks.json"])
    fun `lets Codex refuse a shell command or a patch without the launcher where the guard ran, and pass the rest`(
        path: String
    ) {
        val guarded = withoutLauncher("guarded", guarded = true).root
        val plain = withoutLauncher("plain", guarded = false).root
        val groups = hooks(path).getValue("PreToolUse")
        val refuse = { root: Path ->
            groups.flatMap { g -> g.commands.map { run(it, root, before("codex", g, root)) } }
        }
        val rest = (hooks(path) - "PreToolUse").mapValues { (_, others) -> others.flatMap { it.commands } }
        val after =
            rest.flatMap { (event, commands) ->
                commands.map { run(it, guarded, Events.text("codex", CODEX_EVENTS.getValue(event), guarded)) }
            }

        val refused = refuse(guarded)
        val elsewhere = refuse(plain)

        assertThat(groups).allMatch(::guards)
        assertThat(refused).isNotEmpty.allSatisfy { (code, output) ->
            assertThat(code).isZero()
            assertThat(decision(output)).isEqualTo("deny")
        }
        assertThat(elsewhere + after).isNotEmpty.containsOnly(0 to "")
    }

    @Test
    fun `asks in a linked worktree on a branch without the launcher, by the state of the guard of the repository`() {
        val linked = outside.resolve("linked")
        withoutLauncher("main", guarded = true).git("worktree", "add", "-q", "-b", "old", linked.toString())
        val group = hooks("plugins/code-slop/hooks/claude-settings.json").getValue("PreToolUse").first(::guards)
        val environment = mapOf("CLAUDE_PROJECT_DIR" to linked.toString())

        val (code, output) = run(group.commands.single(), linked, before("claude", group, linked), environment)

        assertThat(code).isZero()
        assertThat(decision(output)).isEqualTo("ask")
    }

    @Test
    fun `asks about a push after a switch to a branch from before code-slop, where a prompt started the guard`() {
        val project = Repository(outside.resolve("adopted"))
        project.write("a.txt", "a\n")
        project.commit()
        project.git("branch", "old")
        project.write("code-slop.toml", "[review]\nrequired = true\n")
        project.write(".claude/hooks/code-slop-hook.sh", "#!/bin/sh\nexit 0\n")
        project.commit()
        Dispatcher(project.root).handle(Events.parse("claude", "user-prompt-submit", project.root))
        project.git("switch", "-q", "old")
        val claude = hooks("plugins/code-slop/hooks/claude-settings.json").getValue("PreToolUse").first(::guards)
        val codex = hooks("plugins/code-slop/hooks/codex-hooks.json").getValue("PreToolUse").first(::guards)
        val environment = mapOf("CLAUDE_PROJECT_DIR" to project.root.toString())

        val asked = run(claude.commands.single(), project.root, before("claude", claude, project.root), environment)
        val refused = run(codex.commands.single(), project.root, before("codex", codex, project.root))

        assertThat(decision(asked.second)).isEqualTo("ask")
        assertThat(decision(refused.second)).isEqualTo("deny")
    }

    @Test
    fun `runs the launcher of the plugin in this checkout with the jar that the checkout builds`() {
        val project = Repository(outside.resolve("checkout"))
        val launcher = project.root.resolve(".claude/hooks/code-slop-hook.sh")
        Files.createDirectories(launcher.parent)
        Files.copy(repository.resolve(".claude/hooks/code-slop-hook.sh"), launcher)
        project.write("plugins/code-slop/hooks/code-slop-hook.sh", $$"printf '%s|%s|' \"$CODE_SLOP_JAR\" \"$*\"\ncat\n")

        val (code, output) =
            run("sh .claude/hooks/code-slop-hook.sh --session", project.root, "{}", mapOf("CODE_SLOP_JAR" to "/opt/x"))

        assertThat(code).isZero()
        assertThat(output).isEqualTo("${project.root}/cli/build/libs|--session|{}")
    }

    @Test
    fun `registers in this repository the Codex hooks of the template, with its description and status messages`() {
        val template = Json.parse(repository.resolve("plugins/code-slop/hooks/codex-hooks.json").toFile().readText())

        assertThat(Json.parse(repository.resolve(".codex/hooks.json").toFile().readText())).isEqualTo(template)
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
