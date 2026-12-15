package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The briefs and reports that `Handovers` reads from the tool calls of Claude Code, Codex, and pi. */
class HandoversTest {
    @TempDir
    lateinit var work: Path

    private fun event(
        tool: String,
        input: String
    ): HookEvent =
        HookEvent.parse("""{"hook_event_name":"PreToolUse","tool_name":"$tool","tool_input":$input}""", work)!!

    @Test
    fun `reads the brief of the subagent tools of Claude Code and pi`() {
        val briefs =
            listOf(
                event("Agent", """{"prompt":"Fix the parser."}"""),
                event("SendMessage", """{"to":"a","message":"Fix the parser."}"""),
                event("SendMessage", """{"to":"a","content":"Fix the parser."}"""),
                event("steer_subagent", """{"agent_id":"a","message":"Fix the parser."}""")
            ).map(Handovers::brief)

        assertThat(briefs).containsOnly("Fix the parser.")
    }

    @Test
    fun `reads the tasks of the example subagent of pi in their order`() {
        val single = event("subagent", """{"agent":"a","task":"First."}""")
        val parallel = event("subagent", """{"tasks":[{"agent":"a","task":"First."},{"agent":"b","task":"Second."}]}""")
        val chain = event("subagent", """{"chain":[{"agent":"a","task":"First."},{"agent":"b"}]}""")

        assertThat(listOf(single, parallel, chain).map(Handovers::brief))
            .containsExactly("First.", "First.\n\nSecond.", "First.")
    }

    @Test
    fun `does not read a brief of another tool, of an empty text, or of an encrypted message`() {
        val none =
            listOf(
                event("Bash", """{"command":"gh pr create"}"""),
                event("Agent", """{"prompt":"  "}"""),
                event("subagent", """{"agent":"a"}"""),
                event("collaborationspawn_agent", """{"message":"gAAAAAB"}""")
            ).map(Handovers::brief)

        assertThat(none).containsOnly(null)
    }

    @Test
    fun `reads the report of the hand-back of a Claude Code subagent`() {
        assertThat(Handovers.report(event("SubagentHandback", """{"message":"Done."}"""))).isEqualTo("Done.")
        assertThat(Handovers.report(event("SubagentHandback", """{"message":""}"""))).isNull()
        assertThat(Handovers.report(event("Agent", """{"prompt":"Done."}"""))).isNull()
    }
}
