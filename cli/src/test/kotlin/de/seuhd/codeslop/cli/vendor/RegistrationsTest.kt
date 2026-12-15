package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** The Claude Code and Codex hook registrations in a repository, checked against the templates of the plugin. */
class RegistrationsTest {
    @TempDir
    lateinit var root: Path

    private val plugin = Resources.bundled()
    private val launcher = ".claude/hooks/code-slop-hook.sh"

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private fun violations(
        agents: List<String> = listOf("claude", "codex"),
        config: String = ""
    ) = Registrations(root, plugin, launcher, agents, Config(Toml.parse(config))).violations()

    @Test
    fun `a configured launcher needs registrations of its own path, and the snippet names it`() {
        write(".claude/settings.json", plugin.read("hooks/claude-settings.json"))
        val tools = "tools/hooks/code-slop-hook.sh"

        val violations = Registrations(root, plugin, tools, listOf("claude")).violations()

        assertThat(violations).isNotEmpty().allSatisfy {
            assertThat(it.message).contains("/$tools").doesNotContain(launcher)
        }
    }

    @Test
    fun `the registrations of the templates pass`() {
        write(".claude/settings.json", plugin.read("hooks/claude-settings.json"))
        write(".codex/hooks.json", plugin.read("hooks/codex-hooks.json"))

        assertThat(violations()).isEmpty()
        assertThat(violations(config = "[review]\nrequired = true\n[hook]\nposts = true\n")).isEmpty()
    }

    // ADR-016 the groups of the template by event
    private fun groups(template: String): List<Pair<String, Map<*, *>>> =
        ((Json.parse(plugin.read("hooks/$template")) as Map<*, *>)["hooks"] as Map<*, *>).flatMap { (event, groups) ->
            (groups as List<*>).map { event.toString() to it as Map<*, *> }
        }

    // ADR-016 the template with the command of each group of the [events] replaced by a plain call of the launcher,
    // which keeps the flag --session of a command
    private fun withPlainCommands(
        template: String,
        command: String,
        events: (String) -> Boolean = { it == "PreToolUse" }
    ): String {
        val hooks =
            groups(template).groupBy({ it.first }) { (event, group) ->
                val session = "--session" in group.toString()
                val plain = mapOf("type" to "command", "command" to if (session) "$command --session" else command)
                if (events(event)) group + ("hooks" to listOf(plain)) else group
            }
        return Json.write(mapOf("hooks" to hooks))
    }

    // ADR-016 the event and the group of the template that each violation names as the one to use
    private fun named(violations: List<Violation>): List<Pair<String, Any?>> =
        violations.map { violation ->
            val (event, group) = violation.message.substringAfter("Use in hooks.").split(": ", limit = 2)
            event to Json.parse(group)
        }

    // ADR-016 the violations that name a group to add, by the event and the group
    private fun added(violations: List<Violation>): List<Pair<String, Any?>> =
        violations.filter { "Add to hooks." in it.message }.map { violation ->
            val (event, group) = violation.message.substringAfter("Add to hooks.").split(": ", limit = 2)
            event to Json.parse(group)
        }

    @Test
    fun `refuses a command of another form before a tool call, and needs the group of the template where needed`() {
        write(".claude/settings.json", withPlainCommands("claude-settings.json", CLAUDE_PLAIN))
        write(".codex/hooks.json", withPlainCommands("codex-hooks.json", CODEX_PLAIN))
        val before = TEMPLATES.flatMap(::groups).filter { it.first == "PreToolUse" }
        val shells = before.filter { "Bash" in it.second["matcher"].toString() }

        val plain = violations()
        val posts = violations(config = "[hook]\nposts = true\n")
        val required = violations(config = "[review]\nrequired = true\n")

        assertThat(named(plain.filter { "Use in hooks." in it.message })).containsExactlyInAnyOrderElementsOf(before)
        assertThat(added(plain)).isEmpty()
        assertThat(added(posts)).containsExactlyInAnyOrderElementsOf(shells)
        assertThat(added(required)).containsExactlyInAnyOrderElementsOf(before)
    }

    @Test
    fun `refuses a command of another form in the groups of the other events, also in the groups of the session`() {
        write(".claude/settings.json", withPlainCommands("claude-settings.json", CLAUDE_PLAIN) { it != "PreToolUse" })
        write(".codex/hooks.json", withPlainCommands("codex-hooks.json", CODEX_PLAIN) { it != "PreToolUse" })
        val others = TEMPLATES.flatMap(::groups).filter { it.first != "PreToolUse" }

        val always = violations()

        assertThat(named(always.filter { "Use in hooks." in it.message })).containsExactlyInAnyOrderElementsOf(others)
        assertThat(added(always).map { it.first }).containsExactlyInAnyOrder(
            "UserPromptSubmit",
            "PostToolUse",
            "PostToolUseFailure",
            "Stop",
            "UserPromptSubmit",
            "PostToolUse",
            "Stop"
        )
    }

    @Test
    fun `refuses a leftover group with another command beside the groups of the template`() {
        val claude = Json.parse(plugin.read("hooks/claude-settings.json")) as Map<*, *>
        val plain = mapOf("type" to "command", "command" to CLAUDE_PLAIN)
        val leftover = mapOf("matcher" to "Bash|PowerShell|Monitor", "hooks" to listOf(plain))
        val hooks =
            (claude["hooks"] as Map<*, *>).mapValues { (event, groups) ->
                if (event == "PreToolUse") (groups as List<*>) + leftover else groups
            }
        write(".claude/settings.json", Json.write(mapOf("hooks" to hooks)))
        val template = groups("claude-settings.json").first { it.first == "PreToolUse" }

        val found = violations(listOf("claude"), "[review]\nrequired = true\n")

        assertThat(named(found)).containsExactly(template)
    }

    @Test
    fun `a missing event names the snippet to add, and an unknown event fails`() {
        val command = Json.write(((groups("claude-settings.json").first { it.first == "Stop" }.second)["hooks"]))
        val settings =
            """{"hooks": {"PostToolUse": [{"matcher": "Bash|PowerShell|Monitor|Edit|Write|MultiEdit",
            "hooks": $command}], "Notification": [{"hooks": $command}]}}"""
        write(".claude/settings.json", settings)

        val events = violations(listOf("claude")).map { violation -> EVENTS.first { it in violation.message } }

        assertThat(events).containsExactlyInAnyOrder("UserPromptSubmit", "PostToolUseFailure", "Stop", "Notification")
        assertThat(violations(listOf("claude")).map { it.path }).containsOnly(".claude/settings.json")
        assertThat(violations(listOf("claude")).first().message).contains("Add to hooks.UserPromptSubmit: {")
    }

    @Test
    fun `a matcher that leaves out a tool of the template counts as missing, and an agent can be left out`() {
        write(
            ".claude/settings.json",
            plugin.read("hooks/claude-settings.json").replace(POST_MATCHER, "Bash|Edit")
        )

        assertThat(violations(listOf("claude")).map { it.message.substringBefore(" that runs") })
            .containsExactly("registers no PostToolUse hook")
        assertThat(violations(emptyList())).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["*", ""])
    fun `accepts a group with the matcher star or an empty one, which reaches every tool`(matcher: String) {
        write(
            ".claude/settings.json",
            plugin.read("hooks/claude-settings.json").replace("\"$POST_MATCHER\"", "\"$matcher\"")
        )

        assertThat(violations(listOf("claude"))).isEmpty()
    }

    @Test
    fun `needs the hook before a tool call only for posts, and the hooks of the session only for a part of it`() {
        val claude = Json.parse(plugin.read("hooks/claude-settings.json")) as Map<*, *>
        val codex = Json.parse(plugin.read("hooks/codex-hooks.json")) as Map<*, *>
        write(".claude/settings.json", Json.write(mapOf("hooks" to (claude["hooks"] as Map<*, *>) - "PreToolUse")))
        val repositoryOnly =
            (codex["hooks"] as Map<*, *>)
                .mapValues { (_, groups) ->
                    (groups as List<*>).filter { "--session" !in it.toString() }
                }.filterValues { it.isNotEmpty() } - "PreToolUse"
        write(".codex/hooks.json", Json.write(mapOf("hooks" to repositoryOnly)))

        val parts = violations(config = "[hook]\nposts = true\n[session]\nreplies = true\n")

        assertThat(violations()).isEmpty()
        assertThat(parts.map { it.path to it.message.substringBefore(" that runs") }).containsExactlyInAnyOrder(
            ".claude/settings.json" to "registers no PreToolUse hook",
            ".codex/hooks.json" to "registers no UserPromptSubmit hook",
            ".codex/hooks.json" to "registers no PreToolUse hook",
            ".codex/hooks.json" to "registers no SubagentStop hook",
            ".codex/hooks.json" to "registers no Stop hook"
        )
    }

    @Test
    fun `needs the hooks of the session of Codex for the rule of work for later alone`() {
        val codex = Json.parse(plugin.read("hooks/codex-hooks.json")) as Map<*, *>
        val repositoryOnly =
            (codex["hooks"] as Map<*, *>)
                .mapValues { (_, groups) ->
                    (groups as List<*>).filter { "--session" !in it.toString() }
                }.filterValues { it.isNotEmpty() }
        write(".codex/hooks.json", Json.write(mapOf("hooks" to repositoryOnly)))

        val parts = violations(listOf("codex"), "[session]\ndeferred-work = true\n")

        assertThat(violations(listOf("codex"))).isEmpty()
        assertThat(parts.map { it.message.substringBefore(" that runs") }).containsExactlyInAnyOrder(
            "registers no UserPromptSubmit hook",
            "registers no SubagentStop hook",
            "registers no Stop hook"
        )
    }

    @Test
    fun `accepts the groups of the session next to the template in the settings of Claude Code`() {
        val claude = Json.parse(plugin.read("hooks/claude-settings.json")) as Map<*, *>
        val command = mapOf("type" to "command", "command" to $$"\"$CLAUDE_PROJECT_DIR\"/$$launcher --session")
        val groups =
            mapOf(
                "UserPromptSubmit" to mapOf("hooks" to listOf(command)),
                "PreToolUse" to mapOf("matcher" to "SubagentHandback", "hooks" to listOf(command)),
                "Stop" to mapOf("hooks" to listOf(command))
            )
        val hooks =
            (claude["hooks"] as Map<*, *>).mapValues { (event, list) ->
                (list as List<*>) + listOfNotNull(groups[event])
            }
        write(".claude/settings.json", Json.write(mapOf("hooks" to hooks)))

        assertThat(violations(listOf("claude"), "[session]\ndeferred-work = true\n")).isEmpty()
    }

    @Test
    fun `needs the hook before a shell command for posts, and the hook before an edit tool only for reviews`() {
        val claude = Json.parse(plugin.read("hooks/claude-settings.json")) as Map<*, *>
        write(".claude/settings.json", Json.write(mapOf("hooks" to (claude["hooks"] as Map<*, *>) - "PreToolUse")))

        val matchers =
            violations(listOf("claude"), "[hook]\nposts = true\n").map { violation ->
                (Json.parse(violation.message.substringAfter(": ")) as Map<*, *>)["matcher"]
            }

        assertThat(matchers).containsExactly("Bash|PowerShell|Monitor")
    }

    @Test
    fun `needs the hooks of the start and the end of a subagent in Claude Code only where reviews are required`() {
        val claude = Json.parse(plugin.read("hooks/claude-settings.json")) as Map<*, *>
        val hooks =
            (claude["hooks"] as Map<*, *>).mapValues { (_, groups) ->
                (groups as List<*>).filter {
                    "Agent" !in
                        it.toString()
                }
            }
        write(".claude/settings.json", Json.write(mapOf("hooks" to hooks - "SubagentStop")))

        val required = violations(listOf("claude"), "[review]\nrequired = true\n")

        assertThat(violations(listOf("claude"))).isEmpty()
        assertThat(required.map { it.message.substringBefore(" that runs") }).containsExactlyInAnyOrder(
            "registers no PreToolUse hook",
            "registers no PostToolUse hook",
            "registers no SubagentStop hook"
        )
    }

    @Test
    fun `needs the hooks before a shell command and an edit tool in both clients where reviews are required`() {
        fun without(template: String): String {
            val hooks = (Json.parse(plugin.read("hooks/$template")) as Map<*, *>)["hooks"] as Map<*, *>
            val groups = (hooks["PreToolUse"] as List<*>).filter { "Agent" in it.toString() }
            return Json.write(mapOf("hooks" to hooks + ("PreToolUse" to groups)))
        }
        write(".claude/settings.json", without("claude-settings.json"))
        write(".codex/hooks.json", without("codex-hooks.json"))

        val required = violations(config = "[review]\nrequired = true\n")

        assertThat(violations()).isEmpty()
        assertThat(required.map { it.path to it.message.substringAfter("Add to hooks.PreToolUse: ") })
            .hasSize(GUARD_HOOKS)
            .allSatisfy { (_, snippet) -> assertThat(snippet).contains("matcher") }
        assertThat(
            required.map { it.message }
        ).anyMatch { "Edit|Write|MultiEdit|NotebookEdit" in it }.anyMatch { "apply_patch" in it }
    }

    private fun withTool(
        template: String,
        matcher: String
    ): String {
        val settings = Json.parse(plugin.read("hooks/$template")) as Map<*, *>
        val hooks = settings["hooks"] as Map<*, *>
        val group = (hooks["PreToolUse"] as List<*>).first() as Map<*, *>
        val groups = hooks["PreToolUse"] as List<*> + (group + ("matcher" to matcher))
        return Json.write(mapOf("hooks" to hooks + ("PreToolUse" to groups)))
    }

    @Test
    fun `needs a hook before the call of each tool of post-tools in Claude Code and Codex`() {
        write(".claude/settings.json", plugin.read("hooks/claude-settings.json"))
        write(".codex/hooks.json", plugin.read("hooks/codex-hooks.json"))
        val config = "[hook]\nposts = true\npost-tools = [{ name = \"mcp__chat__post_message\" }]\n"

        val missing = violations(config = config)

        val snippet = Json.parse(missing.first().message.substringAfter(": ")) as Map<*, *>

        assertThat(missing.map { it.path }).containsExactlyInAnyOrder(".claude/settings.json", ".codex/hooks.json")
        assertThat(missing).allMatch { "mcp__chat__post_message" in it.message }
        assertThat(snippet["matcher"]).isEqualTo("mcp__chat__post_message")
        assertThat(snippet["hooks"] as List<*>).singleElement().asString().contains("code-slop-hook.sh")
    }

    @Test
    fun `gives the group of the template before a tool call, with the matcher of the tool, as the snippet to add`() {
        write(".codex/hooks.json", plugin.read("hooks/codex-hooks.json"))
        val config = "[hook]\nposts = true\npost-tools = [{ name = \"mcp__chat__post_message\" }]\n"
        val template = (Json.parse(plugin.read("hooks/codex-hooks.json")) as Map<*, *>)["hooks"] as Map<*, *>
        val group = (template["PreToolUse"] as List<*>).first() as Map<*, *>

        val snippet = Json.parse(violations(listOf("codex"), config).single().message.substringAfter(": "))

        assertThat(snippet).isEqualTo(group + ("matcher" to "mcp__chat__post_message"))
    }

    @ParameterizedTest
    @CsvSource(
        "mcp__chat__post_message, mcp__chat__post_message, true",
        "mcp__chat__post_message, mcp__chat__.*, true",
        "mcp__chat__post_message, mcp__mail__send|mcp__chat__post_message, true",
        "mcp__chat__post_message, mcp__mail__.*, false",
        "mcp__chat__.*, mcp__chat__.*, true",
        "mcp__chat__.*, mcp__.*, false",
        "mcp__chat__.*, *, true"
    )
    fun `accepts a matcher that reaches the tool of post-tools`(
        tool: String,
        matcher: String,
        reaches: Boolean
    ) {
        write(".claude/settings.json", withTool("claude-settings.json", matcher))
        val config = "[hook]\nposts = true\npost-tools = [{ name = \"$tool\" }]\n"

        assertThat(violations(listOf("claude"), config).isEmpty()).isEqualTo(reaches)
    }

    @Test
    fun `does not need a hook for a tool of post-tools while the posts are off`() {
        write(".claude/settings.json", plugin.read("hooks/claude-settings.json"))

        assertThat(violations(listOf("claude"), "[hook]\npost-tools = [{ name = \"mcp__chat__post\" }]\n")).isEmpty()
    }

    private companion object {
        val TEMPLATES = listOf("claude-settings.json", "codex-hooks.json")
        const val CLAUDE_PLAIN = $$"\"$CLAUDE_PROJECT_DIR\"/.claude/hooks/code-slop-hook.sh"
        const val CODEX_PLAIN = "exec sh \"$(pwd)/.claude/hooks/code-slop-hook.sh\""
        val EVENTS = listOf("UserPromptSubmit", "PostToolUseFailure", "Stop", "Notification")
        const val GUARD_HOOKS = 4
        const val POST_MATCHER = "Bash|PowerShell|Monitor|Edit|Write|MultiEdit"
    }
}
