package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

class HookEventTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `reads the command of a shell call`(client: String) {
        val event = Events.parse(client, "post-tool-use-bash", work, command = "git commit -m \"x\"")

        assertThat(event.name).isEqualTo("PostToolUse")
        assertThat(event.tool).isEqualTo("bash")
        assertThat(event.command).isEqualTo("git commit -m \"x\"")
        assertThat(event.cwd).isEqualTo(work)
        assertThat(event.isStop).isFalse()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `reads the edited file`(client: String) {
        val event = Events.edit(client, work, "docs/a.md")

        assertThat(Commands.editedFiles(event)).containsExactly(work.resolve("docs/a.md"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `reads the end of a turn and whether a Stop hook blocked it before`(client: String) {
        val first = Events.parse(client, "stop", work, active = false)
        val again = Events.parse(client, "stop", work, active = true)

        assertThat(first.isStop).isTrue()
        assertThat(first.stopHookActive).isFalse()
        assertThat(again.stopHookActive).isTrue()
        assertThat(again.sessionId).isEqualTo("s-$client")
    }

    @Test
    fun `falls back to the working directory when the event names none that exists`() {
        val event = HookEvent.parse("""{"hook_event_name":"Stop","cwd":"/does/not/exist"}""", work)

        assertThat(event?.cwd).isEqualTo(work)
    }

    @Test
    fun `does not read an event from text that is not a JSON object`() {
        assertThat(HookEvent.parse("[1]", work)).isNull()
        assertThat(HookEvent.parse("not json", work)).isNull()
    }

    @Test
    fun `reads the working directory of the event before the fallback`() {
        val event = HookEvent.parse("""{"cwd":"$work"}""", work.resolve("missing"))

        assertThat(event?.cwd).isEqualTo(work)
    }

    @Test
    fun `reads an event without name as a tool call and a subagent stop as the end of a turn`() {
        val call = HookEvent.parse("""{"tool_name":"Write","tool_input":{"path":"a.md"}}""", work)
        val subagent = HookEvent.parse("""{"hook_event_name":"SubagentStop"}""", work)

        assertThat(call?.name).isEqualTo("PostToolUse")
        assertThat(call?.isStop).isFalse()
        assertThat(call?.file).isEqualTo("a.md")
        assertThat(subagent?.isStop).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `distinguishes the clients`(client: String) {
        val event = Events.parse(client, "pre-tool-use-bash", work, command = "gh pr create --body x", id = "t-9")

        assertThat(event.client).isEqualTo(client)
        assertThat(event.toolUseId).isEqualTo("t-9")
        assertThat(event.input["command"]).isEqualTo("gh pr create --body x")
    }

    @Test
    fun `reads whether the client can ask the user, which Codex and pi without a UI cannot`() {
        val text = Events.text("pi", "pre-tool-use-bash", work, command = "git config core.fsmonitor x")
        val headless = checkNotNull(HookEvent.parse(text.replace("\"has_ui\":true", "\"has_ui\":false"), work))
        val events = listOf("claude", "codex", "pi").map { Events.parse(it, "pre-tool-use-bash", work) } + headless

        val answers = events.map { Answers.ask(it.client, listOf("git runs another command"), it.canAsk) }

        assertThat(events.map { it.client }).containsExactly("claude", "codex", "pi", "pi")
        assertThat(events.map { it.canAsk }).containsExactly(true, false, true, false)
        assertThat(answers.map { it::class }).containsExactly(
            TextGuard.Decision.Ask::class,
            TextGuard.Decision.Deny::class,
            TextGuard.Decision.Ask::class,
            TextGuard.Decision.Deny::class
        )
    }

    @Test
    fun `reads the subagent and the last message of a subagent stop`() {
        val event = Events.parse("codex", "subagent-stop", work, text = "Done.")

        assertThat(event.agentId).isNotBlank()
        assertThat(event.lastMessage).isEqualTo("Done.")
        assertThat(event.isStop).isTrue()
    }
}
