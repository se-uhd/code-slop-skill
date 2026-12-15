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
 * The review witness in the session record: the Claude Code events that start and end a subagent, passed through the
 * hook dispatcher, with the briefs from `references/briefs.md` (ADR 016).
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
    fun `finds the reviewer of documentation in a brief with the additions for a change and for its area`() {
        val additions =
            listOf("Addition to the brief of a reviewer of a change", "Addition for the area documentation")
                .joinToString("\n\n") { block(it).replace(Regex("""<[^<>]*>"""), "code-slop") }
        val brief =
            template("a reviewer", area = "documentation (Documentation)")
                .replace("\nSeverity\n", "\n$additions\n\nSeverity\n")

        assertThat(brief).contains("no-personification")
        assertThat(briefs.roles(brief))
            .containsExactlyEntriesOf(mapOf(Briefs.REVIEWER to "documentation (Documentation)"))
        assertThat(briefs.run(brief)).isEqualTo(Briefs.Run("20261205T100000Z", BASE, TARGET))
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
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n### robustness-2: refuted\n$PART")

        val subagent = subagents().single()

        assertThat(subagent.roles.keys).containsExactly(Briefs.DISPROVER)
        assertThat(subagent.client).isEqualTo("claude")
        assertThat(subagent.belongsTo(Briefs.Run("20261205T100000Z", BASE, "$TARGET${"0".repeat(28)}"))).isTrue()
        assertThat(subagent.verdicts).containsExactlyEntriesOf(
            mapOf(
                "robustness-1" to "major",
                "robustness-2" to "refuted",
                "robustness-3" to Subagent.CONFIRMED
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
    fun `records the result of a subagent in the background from the last message of SubagentStop`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent-async", text = template("the disproving pass"))
        handle(
            Events
                .text("claude", "subagent-stop", reviews.root)
                .replace("\"agent_type\"", "\"last_assistant_message\":\"### robustness-1: refuted\\n\",\"agent_type\"")
        )

        val subagent = subagents().single()

        assertThat(subagent.verdicts).containsExactlyEntriesOf(mapOf("robustness-1" to "refuted"))
        assertThat(subagent.end).isEqualTo("2026-12-05T10:00:00Z")
    }

    @Test
    fun `sums the tokens of the usage of a call in the foreground that does not give a total`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        handle(
            Events
                .text("claude", "post-tool-use-agent", reviews.root, command = "### robustness-1: refuted\n")
                .replace("\"totalTokens\":42000", USAGE)
        )

        assertThat(subagents().single().tokens).isEqualTo(42000L)
    }

    @Test
    fun `keeps each field of a subagent in the session record, and Claude Code as the client of one without it`() {
        val subagent =
            Subagent(
                call = "call-1",
                agent = "a-1",
                client = "codex",
                name = "Review the parser",
                brief = "b".repeat(64),
                roles = mapOf(Briefs.REVIEWER to "robustness (Robustness)"),
                run = Briefs.Run("20261205T100000Z", BASE, TARGET),
                start = "2026-12-05T10:00:00Z",
                end = "2026-12-05T10:01:00Z",
                result = "r".repeat(64),
                verdicts = mapOf("robustness-1" to "major"),
                states = mapOf("F1" to "closed"),
                added = mapOf("new-1" to "minor"),
                messages = listOf("m".repeat(64)),
                tokens = 42000,
                millis = 61000
            )

        reviews.witness("s-claude", subagent)

        assertThat(subagents()).containsExactly(subagent)
        assertThat(Subagent.of(mapOf("call" to "call-2"))?.client).isEqualTo("claude")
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

    private fun handle(text: String) {
        dispatcher.handle(checkNotNull(HookEvent.parse(text, reviews.root)))
    }

    private fun message(to: String) {
        val text =
            Events
                .text("claude", "pre-tool-use-send-message", reviews.root, text = "Refute robustness-1.", id = "m-$to")
                .replace("a99d7bc686c58d4ba", to)
        handle(text)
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
    fun `ties a message to a subagent by its recipient when the call has no field to`() {
        send("user-prompt-submit")
        send("pre-tool-use-agent", text = template("the disproving pass"))
        send("post-tool-use-agent", command = "### robustness-1: confirmed as major\n")

        handle(
            Events
                .text("claude", "pre-tool-use-send-message", reviews.root, text = "Refute robustness-1.", id = "m-1")
                .replace("\"to\":\"a99d7bc686c58d4ba\",", "")
        )

        assertThat(subagents().single().messages).hasSize(1)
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
        handle(unnamed)

        message("disprover")

        assertThat(subagents().map { it.call to it.messages.size }).containsExactly("call-1" to 0, "call-2" to 1)
    }

    @Test
    fun `records a subagent on a branch older than the records that the default branch of a remote requires`() {
        val old = Reviews(work.resolve("old"), "[commit]\n").apply { remote() }
        old.repository.git("push", "-q", "-u", "origin", "main")
        old.repository.git("branch", "-q", "feature")
        old.commit("code-slop.toml", "[review]\nrequired = true\n")
        old.repository.git("push", "-q", "origin", "main")
        old.repository.git("checkout", "-q", "feature")
        val hook = Dispatcher(old.root, witness = Witness(clock = clock))

        hook.handle(Events.parse("claude", "user-prompt-submit", old.root))
        hook.handle(Events.parse("claude", "pre-tool-use-agent", old.root, text = template("a reviewer")))

        assertThat(Session(Session.stateDir(Git.commonDir(old.root)!!), "s-claude").read().subagents).hasSize(1)
    }

    @Test
    fun `records a subagent where review required has a value of the wrong type, as the guard counts it`() {
        val wrong = Reviews(work.resolve("wrong"), "[review]\nrequired = \"true\"\n")
        val hook = Dispatcher(wrong.root, witness = Witness(clock = clock))

        val prompt = runCatching { hook.handle(Events.parse("claude", "user-prompt-submit", wrong.root)) }
        hook.handle(Events.parse("claude", "pre-tool-use-agent", wrong.root, text = template("a reviewer")))

        assertThat(prompt.isFailure).isTrue()
        assertThat(Session(Session.stateDir(Git.commonDir(wrong.root)!!), "s-claude").read().subagents).hasSize(1)
    }

    @Test
    fun `records pi as the client of a subagent of pi without a UI`() {
        val prompt = Events.text("pi", "user-prompt-submit", reviews.root)
        val agent =
            Events
                .text("pi", "pre-tool-use-agent", reviews.root, text = template("a reviewer"))
                .replace("\"has_ui\":true", "\"has_ui\":false")

        listOf(prompt, agent).forEach { dispatcher.handle(checkNotNull(HookEvent.parse(it, reviews.root))) }

        val record = Session(Session.stateDir(Git.commonDir(reviews.root)!!), "s-pi").read()
        assertThat(record.subagents.single().client).isEqualTo("pi")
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
        const val PART = "### robustness-3: confirmed in part\n"
        const val USAGE =
            "\"usage\":{\"input_tokens\":30000,\"output_tokens\":2000,\"cache_read_input_tokens\":10000}"
    }
}
