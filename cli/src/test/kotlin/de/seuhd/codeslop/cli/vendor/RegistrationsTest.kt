package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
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

/** The hook registrations of Claude Code and Codex in a repository against the templates of the plugin. */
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
    }

    @Test
    fun `a missing event names the snippet to add, and an unknown event fails`() {
        val settings =
            """{"hooks": {"PostToolUse": [{"matcher": "Bash|Edit|Write|MultiEdit",
            "hooks": [{"type": "command", "command": "x/.claude/hooks/code-slop-hook.sh"}]}],
            "Notification": [{"hooks": [{"type": "command", "command": "x/.claude/hooks/code-slop-hook.sh"}]}]}}"""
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
            plugin.read("hooks/claude-settings.json").replace("Bash|Edit|Write|MultiEdit", "Bash|Edit")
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
            plugin.read("hooks/claude-settings.json").replace("\"Bash|Edit|Write|MultiEdit\"", "\"$matcher\"")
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

        assertThat(matchers).containsExactly("Bash")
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
        ).anyMatch { "Edit|Write|MultiEdit" in it }.anyMatch { "apply_patch" in it }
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
    fun `needs no hook for a tool of post-tools while the posts are off`() {
        write(".claude/settings.json", plugin.read("hooks/claude-settings.json"))

        assertThat(violations(listOf("claude"), "[hook]\npost-tools = [{ name = \"mcp__chat__post\" }]\n")).isEmpty()
    }

    private companion object {
        val EVENTS = listOf("UserPromptSubmit", "PostToolUseFailure", "Stop", "Notification")
        const val GUARD_HOOKS = 4
    }
}
