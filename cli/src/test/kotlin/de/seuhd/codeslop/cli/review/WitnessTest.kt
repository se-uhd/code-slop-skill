package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.Events
import de.seuhd.codeslop.cli.hook.HookEvent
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

    private val markdown =
        listOf("adversarial-review", "adversarial-review-diff").joinToString("\n") {
            checkNotNull(javaClass.getResource("/code-slop/skills/$it/references/briefs.md")).readText()
        }

    private fun block(heading: String): String =
        Regex("""## $heading\n[\s\S]*?```text\n([\s\S]*?)\n```""").find(markdown)!!.groupValues[1]

    private fun template(
        role: String,
        area: String = "robustness (Robustness)",
        run: String = "20261205T100000Z"
    ): String {
        var text =
            block("Brief of $role")
                .replace("<repository>", "code-slop")
                .replace(Regex("""<the key and the title of each area[^>]*>"""), area)
        while ("<" in text) text = text.replace(Regex("""<[^<>]*>"""), "the range 1a2b3c4d5e6f..9f8e7d6c5b4a in /tmp/s")
        val line = block("Line of the run").replace("<run id>", run).replace("<base>", BASE).replace("<target>", TARGET)
        return "$text\n\n$line"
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
        val documentation = briefs.roles(template("a reviewer", area = "documentation (Documentation)"))
        val disprover = briefs.roles(template("the disproving pass"))

        assertThat(reviewer).containsExactlyEntriesOf(mapOf(Briefs.REVIEWER to "robustness (Robustness)"))
        assertThat(documentation).containsExactlyEntriesOf(mapOf(Briefs.REVIEWER to "documentation (Documentation)"))
        assertThat(disprover.keys).containsExactly(Briefs.DISPROVER)
        assertThat(briefs.roles("Review the parser of the repository and report its defects.")).isEmpty()
    }

    @Test
    fun `reads the run and the range from the line of the run, and none from a brief without one or with two`() {
        val brief = template("a reviewer")

        assertThat(briefs.run(brief)).isEqualTo(Briefs.Run("20261205T100000Z", BASE, TARGET))
        assertThat(briefs.run(brief.substringBefore("Review run:") + "The repository is a worktree of $TARGET."))
            .isNull()
        assertThat(briefs.run(brief + "\n" + template("a reviewer", run = "20261205T110000Z"))).isNull()
    }

    @Test
    fun `records the brief of a call of Agent, and the result and the usage of a call in the foreground`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("subagent-stop")
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n### robustness-2: refuted\n")

        val subagent = subagents().single()

        assertThat(subagent.roles.keys).containsExactly(Briefs.DISPROVER)
        assertThat(subagent.client).isEqualTo("claude")
        assertThat(subagent.belongsTo(Briefs.Run("20261205T100000Z", BASE, "$TARGET${"0".repeat(28)}"))).isTrue()
        assertThat(subagent.verdicts).containsExactlyEntriesOf(
            mapOf(
                "robustness-1" to "major",
                "robustness-2" to "refuted"
            )
        )
        assertThat(listOf(subagent.agent, subagent.tokens, subagent.millis))
            .containsExactly("a99d7bc686c58d4ba", 42000L, 61000L)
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

        assertThat(subagent.roles).containsEntry(Briefs.REVIEWER, "robustness (Robustness)")
        assertThat(subagent.states).containsExactlyEntriesOf(mapOf("F1" to "closed"))
        assertThat(subagent.added).containsExactlyEntriesOf(mapOf("new-1" to "minor"))
        assertThat(subagent.result).isNotNull()
        assertThat(subagent.tokens).isNull()
    }

    @Test
    fun `replaces the result of a subagent that SendMessage continued with its last result`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n")
        send("pre-tool-use-subagent-handback", text = "### robustness-1: refuted\n- Reason: the input never comes\n")

        assertThat(subagents().single().verdicts).containsExactlyEntriesOf(mapOf("robustness-1" to "refuted"))
    }

    @Test
    fun `keeps the hash of each text that SendMessage gives a subagent of the session`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n")
        send(
            "pre-tool-use-send-message",
            text = "Rerun the reproduction of robustness-1 in a new clone.",
            id = "call-2"
        )

        val subagent = subagents().single()

        assertThat(subagent.messages).singleElement().matches { it.length == 64 && it != subagent.brief }
        assertThat(subagent.verdicts).containsEntry("robustness-1", "major")
    }

    private fun message(to: String) {
        val text =
            Events
                .text("claude", "pre-tool-use-send-message", reviews.root, text = "Refute robustness-1.", id = "m-$to")
                .replace("a99d7bc686c58d4ba", to)
        dispatcher.handle(checkNotNull(HookEvent.parse(text, reviews.root)))
    }

    @Test
    fun `ties a message to a subagent by its ID or its name, and not to it for another agent`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n")

        message("a-helper-of-the-session")
        val other = subagents().single().messages
        message("a99d7bc686c58d4ba")
        message("Review the parser")

        assertThat(other).isEmpty()
        assertThat(subagents().single().messages).hasSize(2)
    }

    @Test
    fun `ties a message for no known agent to each subagent without an ID and a name`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n")
        val unnamed =
            Events
                .text("claude", "pre-tool-use-agent", reviews.root, text = template("a reviewer"), id = "call-2")
                .replace(Regex(""""description":"[^"]*","""), "")
        dispatcher.handle(checkNotNull(HookEvent.parse(unnamed, reviews.root)))

        message("disprover")

        assertThat(subagents().map { it.call to it.messages.size }).containsExactly("call-1" to 0, "call-2" to 1)
    }

    @Test
    fun `records nothing without review required in the configuration of the turn`() {
        val plain = Reviews(work.resolve("plain"), "[commit]\n")
        val hook = Dispatcher(plain.root, witness = Witness(clock = clock))

        hook.handle(Events.parse("claude", "user-prompt-submit", plain.root))
        hook.handle(Events.parse("claude", "pre-tool-use-agent", plain.root, text = template("a reviewer")))

        assertThat(Session(Session.stateDir(Git.commonDir(plain.root)!!), "s-claude").read().subagents).isEmpty()
    }

    private companion object {
        const val BASE = "1a2b3c4d5e6f0011223344556677889900aabbcc"
        const val TARGET = "9f8e7d6c5b4a"
    }
}
