package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.Events
import de.seuhd.codeslop.cli.hook.HookOutput
import de.seuhd.codeslop.cli.hook.SessionText
import de.seuhd.codeslop.cli.hook.Text
import de.seuhd.codeslop.cli.hook.TextRules
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** The writing rules of the hooks for texts outside of the files, and their exemption comments. */
class WritingTextsTest {
    @TempDir
    lateinit var work: Path

    private val rules = WritingTexts()
    private val config = Config(Toml.parse("[vocabulary.avoid]\ngate = \"the name of the check\"\n"))

    private fun check(
        kind: SessionText,
        vararg texts: Text
    ) = rules.check(work, config, kind, texts.toList())

    @Test
    fun `is the service that the hooks load`() {
        assertThat(TextRules.bundled).isInstanceOf(WritingTexts::class.java)
    }

    @Test
    fun `blocks a post with a typed dash and notes the words that the repository avoids`() {
        val findings = check(SessionText.POST, Text("body", "The gate passes $DASH every line is covered.\n"))

        assertThat(findings.blocking.map { it.toString() }).singleElement().asString().startsWith("body:1: uses U+2014")
        assertThat(findings.notes.map { it.message }).anyMatch {
            "\"gate\"" in it &&
                "(no-avoided-words-in-messages:" in it
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["post", "brief", "report", "reply"])
    fun `keeps the refusal of a rule when the repository also avoids its word, and adds the note`(key: String) {
        val kind = SessionText.entries.single { it.key == key }
        val avoided = Config(Toml.parse("[vocabulary.avoid]\neffortlessly = \"the fact\"\n"))

        val findings = rules.check(work, avoided, kind, listOf(Text("body", "The hook effortlessly fails.\n")))

        val blocking = findings.blocking.map(::rule)
        val notes = findings.notes.map(::rule)
        if (kind == SessionText.REPLY) {
            assertThat(blocking).isEmpty()
            assertThat(notes).contains("no-magic-adverbs", "no-avoided-words-in-messages")
        } else {
            assertThat(blocking).containsExactly("no-magic-adverbs")
            assertThat(notes).containsExactly("no-avoided-words-in-messages")
        }
    }

    @Test
    fun `blocks by the rule key of a finding, whatever the form of the key`() {
        val plugin = work.resolve("plugin")
        Files.createDirectories(plugin.resolve("rules"))
        Files.createDirectories(plugin.resolve("hooks"))
        Files.writeString(
            plugin.resolve("rules/writing.toml"),
            "[[rule]]\nid = \"WR1\"\ntitle = \"A dash\"\ndetection = \"deterministic\"\ndetector = \"characters\"\n" +
                "kinds = [\"post\"]\ncharacters = [\"\\u2014\"]\n"
        )
        Files.writeString(plugin.resolve("hooks/texts.toml"), "[post]\nblocking = [\"WR1\"]\n")
        val resources = Resources(plugin)

        val findings =
            WritingTexts(Catalog.load(resources), resources)
                .check(work, Config.EMPTY, SessionText.POST, listOf(Text("body", "A $DASH B\n")))

        assertThat(findings.blocking.map { it.message }).singleElement().asString().contains("WR1")
        assertThat(findings.notes).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["report", "reply"])
    fun `finds work for later only where the session switches the rule on, and keeps it apart`(key: String) {
        val kind = SessionText.entries.single { it.key == key }
        val text = Text("body", "The parser is done.\n\nLeft for later:\n\n- the changelog entry\n")
        val switched = Config(Toml.parse("[session]\ndeferred-work = true\n"))

        val off = rules.check(work, config, kind, listOf(text))
        val on = rules.check(work, switched, kind, listOf(text))

        assertThat(off.deferred).isEmpty()
        assertThat(off.blocking + off.notes).isEmpty()
        assertThat(on.deferred.map { rule(it) to it.line }).containsExactly("no-deferred-work" to 5)
        assertThat(on.blocking + on.notes).isEmpty()
    }

    @Test
    fun `returns the passages of work for later that name a reason apart, where the session switches the rule on`() {
        val text = Text("reply", "The docs follow in a later PR.\n\nThe push of the later PR waits for your word.\n")
        val switched = Config(Toml.parse("[session]\ndeferred-work = true\n"))

        val on = rules.check(work, switched, SessionText.REPLY, listOf(text))
        val off = rules.check(work, config, SessionText.REPLY, listOf(text))

        assertThat(on.deferred.map { it.line }).containsExactly(1, 3)
        assertThat(on.reasons.map { it.line }).containsExactly(3)
        assertThat(off.reasons).isEmpty()
    }

    @Test
    fun `exempts the items of a list with an exemption comment above its label, and a sentence above its paragraph`() {
        val switched = Config(Toml.parse("[session]\ndeferred-work = true\n"))
        val comment = "<!-- code-slop: allow no-deferred-work the user asked for this list -->"
        val list = "Left for later:\n\n- the changelog entry\n- the index page\n"
        val sentence = "The parser is done.\nThe docs follow in a later PR.\n"
        val check = { body: String -> rules.check(work, switched, SessionText.REPLY, listOf(Text("reply", body))) }

        assertThat(check("$comment\n$list").deferred).isEmpty()
        assertThat(check("$comment\n$sentence").deferred).isEmpty()
        assertThat(check("$comment\n\nThe parser is done.\n\n$list").deferred.map { it.line }).containsExactly(7, 8)
    }

    @Test
    fun `applies the rules of pull requests to a post only`() {
        val text = Text("body", "This PR adds the parser.\n")

        assertThat(check(SessionText.POST, text).notes.map { it.message }).anyMatch { "(no-self-announcement:" in it }
        assertThat(check(SessionText.REPLY, text).notes + check(SessionText.REPLY, text).blocking).isEmpty()
    }

    @Test
    fun `allows the first person in a brief and a reply`() {
        val findings = check(SessionText.BRIEF, Text("brief", "I'll check the parser, and let me know the result.\n"))

        assertThat(findings.blocking + findings.notes).isEmpty()
    }

    @Test
    fun `exempts a block with an exemption comment and every text of the call with allow-file`() {
        val body =
            "<!-- code-slop: allow no-typographic-characters the table quotes the output of the tool -->\n" +
                "A $DASH B\n\nC $DASH D\n"
        val file =
            "<!-- code-slop: allow-file no-typographic-characters the release notes quote the old changelog " +
                "-->\n\nC $DASH D\n"

        val block = check(SessionText.POST, Text("body", body))
        val all = check(SessionText.POST, Text("title", "A $DASH B", markdown = false), Text("body", file))

        assertThat(block.blocking.map { it.line }).containsExactly(4)
        assertThat(all.blocking).isEmpty()
    }

    @Test
    fun `exempts every text of the call with an allow-file comment over two lines`() {
        val file =
            "<!-- code-slop: allow-file no-typographic-characters the release notes\nquote the old changelog -->\n\n" +
                "C $DASH D\n"

        val all = check(SessionText.POST, Text("title", "A $DASH B", markdown = false), Text("body", file))

        assertThat(all.blocking).isEmpty()
    }

    @Test
    fun `exempts nothing with an allow-file comment that a code block or a code span of the post shows`() {
        val comment =
            "<!-- code-slop: allow-file no-typographic-characters the release notes quote the old " +
                "changelog -->"
        val fenced = "```\n$comment\n```\n\nC $DASH D\n"
        val span = "Write `$comment` to exempt a post.\n\nC $DASH D\n"

        val findings = listOf(fenced, span).map { check(SessionText.POST, Text("body", it)) }

        assertThat(findings.map { it.blocking.map { finding -> finding.line } }).containsOnly(listOf(5), listOf(3))
    }

    @Test
    fun `exempts a brief and a report with an exemption comment`() {
        val text =
            "<!-- code-slop: allow no-typographic-characters the brief quotes the label of the chart -->\n" +
                "The label reads A $DASH B.\n"

        assertThat(check(SessionText.BRIEF, Text("brief", text)).blocking).isEmpty()
        assertThat(check(SessionText.REPORT, Text("report", text)).blocking).isEmpty()
        assertThat(check(SessionText.BRIEF, Text("brief", "The label reads A $DASH B.\n")).blocking).hasSize(1)
    }

    @Test
    fun `reads a title as one line of text, so an exemption comment in it exempts nothing`() {
        val comment = "<!-- code-slop: allow no-typographic-characters the label of a product -->"

        val title = check(SessionText.POST, Text("title", "$comment A $DASH B", markdown = false))
        val body = check(SessionText.POST, Text("body", "$comment\nA $DASH B\n"))

        assertThat(title.blocking).hasSize(1)
        assertThat(body.blocking).isEmpty()
    }

    @Test
    fun `refuses an exemption comment without a reason`() {
        val findings =
            check(SessionText.POST, Text("body", "<!-- code-slop: allow no-typographic-characters -->\nA $DASH B\n"))

        assertThat(findings.blocking).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a post with an exemption comment through in each client`(client: String) {
        val repository = Repository(work.resolve("repo-$client"))
        repository.write("code-slop.toml", "[hook]\nposts = true\n")
        repository.commit()
        val body =
            "<!-- code-slop: allow no-typographic-characters the body quotes the title of the advisory -->\n" +
                "Tomcat $DASH bypass\n"
        val command = "gh pr create --title T --body-file - <<'EOF'\n${body}EOF"
        val dispatcher = Dispatcher(repository.root, texts = rules)

        val exempt = dispatcher.handle(Events.parse(client, "pre-tool-use-bash", repository.root, command = command))
        val plain =
            dispatcher.handle(
                Events.parse(
                    client,
                    "pre-tool-use-bash",
                    repository.root,
                    command = "gh pr comment 1 -b 'A $DASH B'",
                    id = "2"
                )
            )

        assertThat(exempt).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(((Json.parse(plain.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>)["permissionDecision"])
            .isEqualTo("deny")
    }

    private fun rule(violation: Violation): String? =
        RULE
            .findAll(violation.message)
            .lastOrNull()
            ?.groupValues
            ?.get(1)

    private companion object {
        const val DASH = "—"
        val RULE = Regex("""\(([a-z]+(?:-[a-z]+)+):""")
    }
}
