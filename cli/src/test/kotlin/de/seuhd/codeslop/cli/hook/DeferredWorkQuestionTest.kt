package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The question of `no-deferred-work` without the hooks that start it, which `TextHooksTest` runs. */
class DeferredWorkQuestionTest {
    @TempDir
    lateinit var work: Path

    private val config = Config(Toml.parse("[hook]\nstop-blocks = 1\n"))

    private fun guard(
        kind: SessionText,
        agent: String = "a"
    ) = DeferredWorkQuestion.guard(work, config, kind, "s", agent)

    private fun reason(decision: StopGuard.Decision): String = (decision as StopGuard.Decision.Block).reason

    @Test
    fun `asks a reply to end the turn and a report to come again with the answer`() {
        val reply = reason(guard(SessionText.REPLY).decide(listOf("for now"), stopHookActive = false))
        val report = reason(guard(SessionText.REPORT).decide(listOf("for now"), stopHookActive = false))

        assertThat(
            reply
        ).contains("your reply names a later time", "- for now", "say so in one line, and end the turn.")
        assertThat(report).contains("your report names a later time", "give the whole report again")
        assertThat(report).doesNotContain("end the turn")
        assertThat(listOf(reply, report)).allMatch { "<!-- code-slop: allow no-deferred-work" in it }
    }

    @Test
    fun `names the passages of a reply and of a report at the limit of the blocks`() {
        guard(SessionText.REPLY).decide(listOf("for now"), stopHookActive = false)
        guard(SessionText.REPORT).decide(listOf("for now"), stopHookActive = false)

        val reply = guard(SessionText.REPLY).decide(listOf("later"), stopHookActive = true)
        val report = guard(SessionText.REPORT).decide(listOf("later"), stopHookActive = true)

        assertThat(reply).isEqualTo(
            StopGuard.Decision.Allow(
                "code-slop: the reply of the agent names a later time or open work in these passages (1):\n- later"
            )
        )
        assertThat((report as StopGuard.Decision.Allow).message)
            .startsWith("code-slop: a subagent handed back its report with these passages")
    }

    @Test
    fun `keeps the state of a reply apart from the report of each subagent`() {
        guard(SessionText.REPORT, agent = "a").decide(listOf("for now"), stopHookActive = false)

        val again = guard(SessionText.REPORT, agent = "a").decide(listOf("for now"), stopHookActive = true)
        val other = guard(SessionText.REPORT, agent = "b").decide(listOf("for now"), stopHookActive = true)
        val reply = guard(SessionText.REPLY).decide(listOf("for now"), stopHookActive = true)

        assertThat(again).isEqualTo(StopGuard.Decision.Allow(null))
        assertThat(listOf(other, reply)).allMatch { it is StopGuard.Decision.Block }
    }

    @Test
    fun `quotes each passage once without the name of the rule, and the passages with a reason apart`() {
        val passage = Violation("reply", 1, "for now (no-deferred-work: names a later time)")
        val reason = Violation("reply", 2, "after your decision (no-deferred-work: names a reason)")
        val findings = TextFindings(deferred = listOf(passage, passage.copy(line = 3)), reasons = listOf(reason))

        assertThat(DeferredWorkQuestion.quotes(findings)).containsExactly("for now")
        assertThat(DeferredWorkQuestion.reasons(findings)).containsExactly("after your decision")
    }

    @Test
    fun `joins a block of the question with the decision of TextGuard`() {
        val block = StopGuard.Decision.Block("the question")
        val deny = TextGuard.Decision.Deny("a finding")
        val allow = TextGuard.Decision.Allow("a note", user = "a line")

        assertThat(
            DeferredWorkQuestion.merged(deny, block)
        ).isEqualTo(TextGuard.Decision.Deny("a finding\n\nthe question"))
        assertThat(DeferredWorkQuestion.merged(allow, block)).isEqualTo(TextGuard.Decision.Deny("the question"))
    }

    @Test
    fun `adds the message of an allowed question to the lines of an allowed report for the user`() {
        val ended = StopGuard.Decision.Allow("the passages")
        val allow = TextGuard.Decision.Allow("a note", user = "a line")
        val deny = TextGuard.Decision.Deny("a finding")

        assertThat(DeferredWorkQuestion.merged(allow, ended)).isEqualTo(allow.copy(user = "a line\nthe passages"))
        assertThat(
            DeferredWorkQuestion.merged(allow.copy(user = null), ended)
        ).isEqualTo(allow.copy(user = "the passages"))
        assertThat(DeferredWorkQuestion.merged(deny, ended)).isEqualTo(deny)
        assertThat(DeferredWorkQuestion.merged(allow, StopGuard.Decision.Allow(null))).isEqualTo(allow)
        assertThat(DeferredWorkQuestion.merged(allow, null)).isEqualTo(allow)
    }
}
