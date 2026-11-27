package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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

    private fun violations(agents: List<String> = listOf("claude", "codex")) =
        Registrations(root, plugin, launcher, agents).violations()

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

        val messages = violations(listOf("claude")).map { it.path to it.message.substringBefore(" that runs") }

        assertThat(messages).containsExactlyInAnyOrder(
            ".claude/settings.json" to "registers no UserPromptSubmit hook",
            ".claude/settings.json" to "registers no PostToolUseFailure hook",
            ".claude/settings.json" to "registers no Stop hook",
            ".claude/settings.json" to "registers $launcher for Notification, which it does not handle."
        )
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
}
