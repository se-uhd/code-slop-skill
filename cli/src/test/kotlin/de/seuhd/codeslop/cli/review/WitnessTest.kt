package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.Events
import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * The witness of a review in the session record: the events of Claude Code that start and end a subagent, through the
 * dispatcher of the hooks, with the briefs of `references/briefs.md` (ADR 016).
 */
class WitnessTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val clock = Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC)
    private val dispatcher by lazy { Dispatcher(reviews.root, witness = Witness(clock = clock)) }
    private val briefs = Briefs.bundled()

    private fun template(role: String): String {
        val markdown =
            checkNotNull(
                javaClass.getResource("/code-slop/skills/adversarial-review/references/briefs.md")
            ).readText()
        val block = Regex("""## Brief of $role\n[\s\S]*?```text\n([\s\S]*?)\n```""").find(markdown)!!.groupValues[1]
        var text = block.replaceFirst(Regex("""<[^<>]*>"""), "robustness")
        while ("<" in text) text = text.replace(Regex("""<[^<>]*>"""), "1a2b3c4d5e6f in the repository")
        return text
    }

    private fun send(
        name: String,
        text: String = "",
        command: String = "",
        id: String = "call-1"
    ) {
        dispatcher.handle(Events.parse("claude", name, reviews.root, text = text, command = command, id = id))
    }

    private fun subagents(): List<Subagent> =
        Session(Session.stateDir(Git.commonDir(reviews.root)!!), "s-claude").read().subagents

    @Test
    fun `finds the role of a filled brief, the area of a reviewer, and none in another text`() {
        val reviewer = briefs.roles(template("a reviewer") + "\n\nExamples of findings follow.")
        val disprover = briefs.roles(template("the disproving pass"))

        assertThat(reviewer).containsExactlyEntriesOf(mapOf(Briefs.REVIEWER to "robustness"))
        assertThat(disprover.keys).containsExactly(Briefs.DISPROVER)
        assertThat(briefs.roles("Review the parser of the repository and report its defects.")).isEmpty()
    }

    @Test
    fun `records the brief of a call of Agent, and the result and the usage of a call in the foreground`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("subagent-stop")
        send("post-tool-use-agent", command = "### robustness-1: confirmed\n### robustness-2: refuted\n")

        val subagent = subagents().single()

        assertThat(subagent.roles.keys).containsExactly(Briefs.DISPROVER)
        assertThat(subagent.client).isEqualTo("claude")
        assertThat(subagent.names).contains("1a2b3c4d5e6f")
        assertThat(subagent.names("1a2b3c4d5e6f0011223344556677889900aabbcc")).isTrue()
        assertThat(listOf(subagent.agent, subagent.confirmed, subagent.refuted, subagent.tokens, subagent.millis))
            .containsExactly("a99d7bc686c58d4ba", 1, 1, 42000L, 61000L)
        assertThat(subagent.end).isEqualTo("2026-12-05T10:00:00Z")
        assertThat(subagent.brief).hasSize(64).isNotEqualTo(subagent.result)
    }

    @Test
    fun `records the report of a subagent in the background from SubagentHandback, with the states of a verifier`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("a reviewer"))
        send("post-tool-use-agent-async", text = template("a reviewer"))
        send(
            "pre-tool-use-subagent-handback",
            text = "### F1: closed\n- Reason: the fix removes the cause\n\n### new-1. A new defect\n- Severity: minor\n"
        )
        send("subagent-stop")

        val subagent = subagents().single()

        assertThat(subagent.roles).containsEntry(Briefs.REVIEWER, "robustness")
        assertThat(subagent.states).containsExactlyEntriesOf(mapOf("F1" to "closed"))
        assertThat(subagent.added).isEqualTo(1)
        assertThat(subagent.result).isNotNull()
        assertThat(subagent.tokens).isNull()
    }

    @Test
    fun `records nothing without review required in the configuration of the turn`() {
        val plain = Reviews(work.resolve("plain"), "[commit]\n")
        val hook = Dispatcher(plain.root, witness = Witness(clock = clock))

        hook.handle(Events.parse("claude", "user-prompt-submit", plain.root))
        hook.handle(Events.parse("claude", "pre-tool-use-agent", plain.root, text = template("a reviewer")))

        assertThat(Session(Session.stateDir(Git.commonDir(plain.root)!!), "s-claude").read().subagents).isEmpty()
    }
}
