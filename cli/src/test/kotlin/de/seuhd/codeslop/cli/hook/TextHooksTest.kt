package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/**
 * The text hooks with the recorded events of Claude Code, Codex, and pi: posts before a tool call, briefs and reports
 * of subagents, replies, and the files that a turn edited. The fake rules of this test find a typed dash, which blocks,
 * and the word `gate`, which only adds a note. `no-deferred-work` quotes each line with the word `later`, and a quoted
 * line with `waits for` holds a reason. `WritingTextsTest` covers the real rules.
 */
class TextHooksTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private val rules =
        TextRules { _, _, _, texts ->
            fun find(
                needle: String,
                rule: String
            ) = texts.flatMap { text ->
                text.body.lines().mapIndexedNotNull { index, line ->
                    if (needle in line) Violation(text.label, index + 1, "uses \"$needle\" ($rule)") else null
                }
            }
            val deferred =
                texts.flatMap { text ->
                    text.body.lines().mapIndexedNotNull { index, line ->
                        if (LATER in line) Violation(text.label, index + 1, "\"$line\" (no-deferred-work: T)") else null
                    }
                }
            TextFindings(
                find(DASH, "no-typographic-characters"),
                find("gate", "no-figurative-jargon"),
                deferred = deferred,
                reasons = deferred.filter { REASON in it.message }
            )
        }

    private fun dispatcher(session: Boolean = false) = Dispatcher(repository.root, texts = rules, session = session)

    private fun configure(text: String) = configureAt("code-slop.toml", text)

    private fun configureAt(
        path: String,
        text: String
    ) {
        repository.write(path, text)
        repository.commit()
    }

    private fun output(hook: HookOutput): Map<*, *> = Json.parse(hook.stdout) as Map<*, *>

    private fun decision(hook: HookOutput): String? =
        (output(hook)["hookSpecificOutput"] as Map<*, *>)["permissionDecision"] as String?

    private fun reason(hook: HookOutput): String =
        (output(hook)["hookSpecificOutput"] as Map<*, *>)["permissionDecisionReason"].toString()

    private fun context(hook: HookOutput): String =
        (output(hook)["hookSpecificOutput"] as Map<*, *>)["additionalContext"].toString()

    private fun post(
        client: String,
        body: String,
        id: String = "call-1"
    ): HookEvent =
        Events.parse(
            client,
            "pre-tool-use-bash",
            repository.root,
            command = "gh pr create --title T --body '$body'",
            id = id
        )

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `refuses a post with findings before the call, with the findings and the exemption`(client: String) {
        configure("[hook]\nposts = true\n")

        val hook = dispatcher().handle(post(client, "Adds the parser $DASH and its tests."))
        val reason = (output(hook)["hookSpecificOutput"] as Map<*, *>)["permissionDecisionReason"].toString()

        assertThat(hook.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(decision(hook)).isEqualTo("deny")
        assertThat(
            reason
        ).contains("gh pr create --body:1: uses \"$DASH\" (no-typographic-characters)", "<!--")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "pi"])
    fun `asks the user when the agent posts the identical text again`(client: String) {
        configure("[hook]\nposts = true\n")
        dispatcher().handle(post(client, "A $DASH B"))

        val again = dispatcher().handle(post(client, "A $DASH B", id = "call-2"))

        assertThat(decision(again)).isEqualTo("ask")
    }

    @Test
    fun `lets the identical post through with a note in Codex, which cannot ask`() {
        configure("[hook]\nposts = true\n")
        dispatcher().handle(post("codex", "A $DASH B"))

        val again = dispatcher().handle(post("codex", "A $DASH B", id = "call-2"))

        assertThat(decision(again)).isNull()
        assertThat(context(again)).contains("(no-typographic-characters)")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a post with only a note through and counts the refusals again after a prompt`(client: String) {
        configure("[hook]\nposts = true\nstop-blocks = 1\n")
        dispatcher().handle(post(client, "A $DASH B"))
        val atLimit = dispatcher().handle(post(client, "C $DASH D", id = "call-2"))
        dispatcher().handle(Events.parse(client, "user-prompt-submit", repository.root))

        val noted = dispatcher().handle(post(client, "Check the gate.", id = "call-3"))
        val counted = dispatcher().handle(post(client, "E $DASH F", id = "call-4"))

        assertThat(decision(atLimit)).isEqualTo(if (client == "codex") null else "ask")
        assertThat(decision(noted)).isNull()
        assertThat(context(noted)).contains("uses \"gate\" (no-figurative-jargon)")
        assertThat(decision(counted)).isEqualTo("deny")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `refuses a post behind a wrapper or in a loop with the findings of its text`(client: String) {
        configure("[hook]\nposts = true\n")
        val commands =
            listOf(
                "timeout 60 gh pr comment 1 --body 'A $DASH B'",
                $$"for n in 1; do gh pr comment \"$n\" --body 'C $$DASH D'; done",
                "bash -c \"gh issue comment 3 --body 'E $DASH F'\""
            )

        val hooks =
            commands.mapIndexed { index, command ->
                dispatcher().handle(
                    Events.parse(client, "pre-tool-use-bash", repository.root, command = command, id = "w-$index")
                )
            }

        assertThat(hooks.map(::decision)).containsOnly("deny")
        assertThat(hooks.map(::reason)).allMatch { it.contains("(no-typographic-characters)") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `refuses a post whose text it cannot read once, and asks or notes for the identical command`(client: String) {
        configure("[hook]\nposts = true\n")
        val command = $$"gh pr comment 1 --body \"$BODY\""
        val post = { id: String ->
            Events.parse(client, "pre-tool-use-bash", repository.root, command = command, id = id)
        }

        val first = dispatcher().handle(post("u-1"))
        val again = dispatcher().handle(post("u-2"))
        val other = dispatcher().handle(post("u-3").copy(command = $$"gh pr comment 2 --body \"$OTHER\""))

        assertThat(decision(first)).isEqualTo("deny")
        assertThat(reason(first)).contains("gh pr comment --body", "--body-file <file>")
        assertThat(decision(again)).isEqualTo(if (client == "codex") null else "ask")
        assertThat(decision(other)).isEqualTo("deny")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `does not check a post or keep a record in a repository that does not switch the posts on`(client: String) {
        configure("[hook]\nstop-blocks = 3\n")
        val folder = repository.root.resolve(".git/code-slop").toFile()

        val hook = dispatcher().handle(post(client, "A $DASH B"))

        assertThat(hook).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(folder.list().orEmpty()).noneMatch { it.endsWith(".json") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a malformed event before a tool call through without output`(client: String) {
        configure("[hook]\nposts = true\n")
        val event = Events.text(client, "pre-tool-use-bash", repository.root, command = "gh pr create --body x")
        val malformed = listOf(event.replace("\"command\":", "\"command\":5,\"x\":"), event.dropLast(3), "[]")

        val hooks = malformed.map { text -> HookEvent.parse(text, repository.root)?.let { dispatcher().handle(it) } }

        assertThat(hooks).allMatch { it == null || it == HookOutput(CheckResult.EXIT_CLEAN) }
    }

    @Test
    fun `checks the fields of the MCP tools that the configuration names`() {
        configure("[hook]\nposts = true\npost-tools = [{ name = \"mcp__chat__.*\", fields = [\"text\"] }]\n")
        val event =
            """{"session_id":"s","cwd":"${repository.root}","hook_event_name":"PreToolUse",
            |"tool_name":"mcp__chat__post","tool_input":{"text":"Shipped $DASH now"},"tool_use_id":"m-1"}
            """.trimMargin()

        val hook = dispatcher().handle(HookEvent.parse(event, repository.root)!!)

        assertThat(decision(hook)).isEqualTo("deny")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude:pre-tool-use-agent", "claude:pre-tool-use-send-message", "pi:pre-tool-use-agent"])
    fun `refuses a brief with findings once and lets the identical brief through with a note`(event: String) {
        val (client, name) = event.split(':')
        configure("[session]\nbriefs = true\n")
        val brief = { id: String -> Events.parse(client, name, repository.root, text = "Fix it $DASH now.", id = id) }

        val first = dispatcher(session = true).handle(brief("a"))
        val again = dispatcher(session = true).handle(brief("b"))

        assertThat(decision(first)).isEqualTo("deny")
        assertThat(decision(again)).isNull()
        assertThat(context(again)).contains("(no-typographic-characters)")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude:pre-tool-use-agent", "claude:stop", "codex:subagent-stop", "pi:stop"])
    fun `lets a malformed event of the session through without output`(event: String) {
        val (client, name) = event.split(':')
        configure("[session]\nbriefs = true\nreports = true\nreplies = true\n")
        val text = Events.text(client, name, repository.root, text = "x")
        val wrongTypes =
            text
                .replace("\"prompt\":\"x\"", "\"prompt\":5")
                .replace("\"last_assistant_message\":\"x\"", "\"x\":1")
        val malformed = listOf(wrongTypes, text.dropLast(2), "\"$name\"")

        val hooks =
            malformed.mapNotNull { json -> HookEvent.parse(json, repository.root) }.map {
                dispatcher(session = true).handle(it)
            }

        assertThat(hooks).allMatch { it == HookOutput(CheckResult.EXIT_CLEAN) }
    }

    @Test
    fun `checks a brief with the rules of briefs and a report with those of reports`() {
        configure("[session]\nbriefs = true\nreports = true\n")
        val reportsOnly =
            TextRules { root, config, kind, texts ->
                if (kind == SessionText.REPORT) rules.check(root, config, kind, texts) else TextFindings()
            }
        val session = Dispatcher(repository.root, texts = reportsOnly, session = true)
        val handle = { name: String, id: String ->
            session.handle(Events.parse("claude", name, repository.root, text = "Done $DASH all.", id = id))
        }

        val brief = handle("pre-tool-use-agent", "a")
        val report = handle("pre-tool-use-subagent-handback", "b")

        assertThat(listOf(brief, report).map { "\"deny\"" in it.stdout }).containsExactly(false, true)
    }

    @Test
    fun `counts the blocks of each Codex subagent on its own`() {
        configure("[session]\nreports = true\n")
        val stop = { agent: String, text: String, active: Boolean ->
            val json =
                Events
                    .text("codex", "subagent-stop", repository.root, text = text, active = active)
                    .replace(RECORDED_CODEX_AGENT, agent)
            dispatcher(session = true).handle(HookEvent.parse(json, repository.root)!!)
        }

        val first = stop("agent-a", "Done $DASH all.", false)
        val other = stop("agent-b", "Done.\nNow $DASH all.", false)
        val again = stop("agent-a", "Done $DASH all.", true)

        assertThat(listOf(first, other).map { output(it)["decision"] }).containsOnly("block")
        assertThat(output(again).keys).containsExactly("systemMessage")
    }

    private fun brief(id: String): HookOutput =
        dispatcher(session = true).handle(
            Events.parse("claude", "pre-tool-use-agent", repository.root, text = "Fix $id $DASH now.", id = id)
        )

    private fun prompt(client: String = "claude"): HookOutput =
        dispatcher(session = true).handle(Events.parse(client, "user-prompt-submit", repository.root))

    @ParameterizedTest
    @ValueSource(strings = ["", "code-slop.toml"])
    fun `keeps the briefs on for the turn and the next one when the working tree switches them off`(untracked: String) {
        configureAt("config/code-slop.toml", "[session]\nbriefs = true\n")
        prompt()

        val first = brief("a")
        repository.write(untracked.ifEmpty { "config/code-slop.toml" }, "")
        val second = brief("b")
        prompt()
        val next = brief("c")

        assertThat(listOf(first, second, next).map(::decision)).containsOnly("deny")
    }

    @Test
    fun `keeps the briefs on for the turn of a commit that switches them off, and off from the next prompt`() {
        configureAt("config/code-slop.toml", "[session]\nbriefs = true\n")
        prompt()

        val first = brief("a")
        configureAt("config/code-slop.toml", "[session]\nbriefs = false\n")
        val second = brief("b")
        prompt()
        val next = brief("c")

        assertThat(listOf(first, second).map(::decision)).containsOnly("deny")
        assertThat(next).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `records the parts of the start of the turn for the launcher at the prompt`() {
        configure(
            "[hook]\nposts = true\npost-tools = [{ name = \"mcp__chat__.*\" }]\n[session]\nreplies = true\n" +
                "deferred-work = true\n"
        )

        prompt()
        val record = Worktrees(repository.root).session(repository.root, "s-claude").read()

        assertThat(record.checks).containsExactly("posts", "post-tools", "replies", "deferred-work")
        assertThat(record.config(repository.root).bool("session.replies")).isTrue()
    }

    @Test
    fun `keeps blocking the report of a Codex subagent after a commit in the turn that switches the reports off`() {
        configure("[session]\nreports = true\n")
        val stop = { text: String, active: Boolean ->
            val event = Events.parse("codex", "subagent-stop", repository.root, text = text, active = active)
            dispatcher(session = true).handle(event)
        }
        prompt("codex")

        val first = stop("Done $DASH all.", false)
        configure("[session]\nreports = false\n")
        val second = stop("Done.\nNow $DASH all.", true)

        assertThat(listOf(first, second).map { output(it)["decision"] }).containsOnly("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `keeps refusing a post after a commit in the turn that switches the posts off`(client: String) {
        configure("[hook]\nposts = true\n")
        dispatcher().handle(Events.parse(client, "user-prompt-submit", repository.root))
        configure("[hook]\nposts = false\n")

        val hook = dispatcher().handle(post(client, "A $DASH B"))

        assertThat(decision(hook)).isEqualTo("deny")
    }

    @Test
    fun `cannot read the encrypted brief of Codex and lets it through`() {
        configure("[session]\nbriefs = true\n")

        val hook = dispatcher(session = true).handle(Events.parse("codex", "pre-tool-use-spawn-agent", repository.root))

        assertThat(hook).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `refuses the report of a Claude Code subagent once, before the hand-back`() {
        configure("[session]\nreports = true\n")
        val report = { id: String ->
            Events.parse("claude", "pre-tool-use-subagent-handback", repository.root, text = "Done $DASH all.", id = id)
        }

        val first = dispatcher(session = true).handle(report("a"))
        val again = dispatcher(session = true).handle(report("b"))

        assertThat(decision(first)).isEqualTo("deny")
        assertThat(context(again)).contains("(no-typographic-characters)")
    }

    @Test
    fun `makes a Codex subagent rewrite its report under the limits of the Stop guard`() {
        configure("[session]\nreports = true\n")
        val stop = { text: String, active: Boolean ->
            dispatcher(
                session = true
            ).handle(Events.parse("codex", "subagent-stop", repository.root, text = text, active = active))
        }

        val first = stop("Done $DASH all.", false)
        val same = stop("Done $DASH all.", true)
        val clean = stop("Done, all.", true)

        assertThat(output(first)["decision"]).isEqualTo("block")
        assertThat(output(first)["reason"].toString()).contains("report:1: uses \"$DASH\" (no-typographic-characters)")
        assertThat(output(same).keys).containsExactly("systemMessage")
        assertThat(clean).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `notifies the user when the report of a Codex subagent passes at the limit with findings`() {
        configure("[hook]\nstop-blocks = 1\n[session]\nreports = true\n")
        val stop = { text: String, active: Boolean ->
            val event = Events.parse("codex", "subagent-stop", repository.root, text = text, active = active)
            dispatcher(session = true).handle(event)
        }

        val first = stop("Done $DASH all.", false)
        val limit = stop("Done $DASH now.", true)

        assertThat(output(first)["decision"]).isEqualTo("block")
        assertThat(output(limit).keys).containsExactly("systemMessage")
        assertThat(output(limit)["systemMessage"].toString()).contains("(no-typographic-characters)")
    }

    @Test
    fun `does not keep a long quote of a reply or a decision past the next prompt in the session record`() {
        configure("[hook]\nposts = true\n[session]\nreplies = true\n")
        val heading =
            Violation(
                "reply",
                1,
                "uses \"Why The Customer Record Of Jane Roe Fails\" (no-question-headings: a heading)"
            )
        val short = Violation("reply", 3, "uses \"Why It Fails Now\" (no-question-headings: a heading)")
        val replies = mapOf(SessionText.REPLY to listOf(heading, short))
        val quoting = TextRules { _, _, kind, _ -> TextFindings(notes = replies[kind].orEmpty()) }
        val session = Dispatcher(repository.root, texts = quoting, session = true)
        session.handle(
            Events.parse("claude", "stop", repository.root, text = "## Why The Customer Record Of Jane Roe Fails")
        )
        dispatcher().handle(post("claude", "A $DASH B"))
        val record = Worktrees(repository.root).session(repository.root, "s-claude")
        val stored = record.read()

        val note = context(session.handle(Events.parse("claude", "user-prompt-submit", repository.root)))

        assertThat(stored.reply).hasSize(2).noneMatch { "Jane" in it }.anyMatch { "\"Why It Fails Now\"" in it }
        assertThat(stored.decisions).isNotEmpty()
        assertThat(note).contains("(no-question-headings: a heading) on line 1").doesNotContain("Jane")
        assertThat(record.read().decisions).isEmpty()
    }

    @Test
    fun `deletes the old records at a prompt also in a repository with only the hooks of the plugin`() {
        configure("[session]\nreplies = true\n")
        val old = repository.write(".git/code-slop/stop-old-agent", "blocks=1\n")
        Files.setLastModifiedTime(old, FileTime.fromMillis(0))

        prompt()

        assertThat(old).doesNotExist()
    }

    @Test
    fun `lets a Claude Code subagent stop, whose event does not carry a report`() {
        configure("[session]\nreports = true\n")

        val hook = dispatcher(session = true).handle(Events.parse("claude", "subagent-stop", repository.root))

        assertThat(hook).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `notes the findings of a reply at the next prompt, never blocks the reply, and notes them once`(
        client: String
    ) {
        configure("[session]\nreplies = true\n")
        val reply = "The gate passes $DASH the gate holds.\nThe gate is green."

        val stop = dispatcher(session = true).handle(Events.parse(client, "stop", repository.root, text = reply))
        val prompt = dispatcher(session = true).handle(Events.parse(client, "user-prompt-submit", repository.root))
        val next = dispatcher(session = true).handle(Events.parse(client, "user-prompt-submit", repository.root))

        assertThat(stop).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(context(prompt))
            .startsWith("code-slop:")
            .contains(" 3 ")
            .contains(
                "- uses \"gate\" (no-figurative-jargon) on lines 1, 2",
                "- uses \"$DASH\" (no-typographic-characters) on line 1"
            )
        assertThat(next).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "[session]\nbriefs = true\n"])
    fun `does nothing in the session without the part, as the hooks of the plugin run in every project`(
        config: String
    ) {
        repository.write("README.md", "x\n")
        configure(config)
        val events =
            listOf(
                Events.parse("claude", "stop", repository.root, text = "A $DASH B"),
                Events.parse("claude", "user-prompt-submit", repository.root),
                Events.parse("codex", "subagent-stop", repository.root, text = "A $DASH B"),
                Events.parse("claude", "pre-tool-use-subagent-handback", repository.root, text = "A $DASH B"),
                Events.parse("pi", "pre-tool-use-bash", repository.root, command = "gh pr create --body 'A $DASH B'")
            )

        val hooks = events.map { dispatcher(session = true).handle(it) }

        assertThat(hooks).containsOnly(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `writes the record of the turn at a prompt also without a session check, and none without a configuration`() {
        repository.write("README.md", "x\n")
        repository.commit()
        prompt()
        val without = Files.exists(repository.root.resolve(".git/code-slop"))
        configure("[hook]\nposts = true\n")

        prompt()
        val record = Worktrees(repository.root).session(repository.root, "s-claude").read()

        assertThat(without).isFalse()
        assertThat(record.checks).containsExactly("posts")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn while an edited file has findings of its text checks`(client: String) {
        configure("[hook]\nstop-texts = true\n[markdown]\nlimits = \"limits.yml\"\n")
        repository.write("limits.yml", "lineLength: 40\nfiles:\n  - glob: \"**\"\n    source: \"test\"\n")
        repository.commit()
        repository.write("docs/notes.md", "# Notes\n\n${"word ".repeat(12)}\n")
        dispatcher().handle(Events.edit(client, repository.root, "docs/notes.md"))

        val first = dispatcher().handle(Events.parse(client, "stop", repository.root))
        Files.writeString(repository.root.resolve("docs/notes.md"), "# Notes\n\nShort.\n")
        val fixed = dispatcher().handle(Events.parse(client, "stop", repository.root, active = true))

        assertThat(output(first)["decision"]).isEqualTo("block")
        assertThat(output(first)["reason"].toString()).contains("docs/notes.md:3:")
        assertThat(fixed).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `keeps blocking the end of a turn after a commit in the turn that switches stop-texts off`(client: String) {
        configure("[hook]\nstop-texts = true\n[markdown]\nlimits = \"limits.yml\"\n")
        repository.write("limits.yml", "lineLength: 40\nfiles:\n  - glob: \"**\"\n    source: \"test\"\n")
        repository.commit()
        dispatcher().handle(Events.parse(client, "user-prompt-submit", repository.root))
        repository.write("docs/notes.md", "# Notes\n\n${"word ".repeat(12)}\n")
        dispatcher().handle(Events.edit(client, repository.root, "docs/notes.md"))
        configure("[hook]\nstop-texts = false\n[markdown]\nlimits = \"limits.yml\"\n")

        val stop = dispatcher().handle(Events.parse(client, "stop", repository.root))

        assertThat(output(stop)["decision"]).isEqualTo("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `only gives feedback after the edit without stop-texts, as in Coffee Kitty`(client: String) {
        configure("[markdown]\nlimits = \"limits.yml\"\n")
        repository.write("limits.yml", "lineLength: 40\nfiles:\n  - glob: \"**\"\n    source: \"test\"\n")
        repository.commit()
        repository.write("docs/notes.md", "# Notes\n\n${"word ".repeat(12)}\n")

        val edit = dispatcher().handle(Events.edit(client, repository.root, "docs/notes.md"))
        val stop = dispatcher().handle(Events.parse(client, "stop", repository.root))

        assertThat(edit.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(edit.stderr).contains("docs/notes.md:3:")
        assertThat(stop).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `lets a brief through with a note when stop-blocks does not allow a refusal`() {
        configure("[session]\nbriefs = true\n[hook]\nstop-blocks = 0\n")
        val brief = Events.parse("claude", "pre-tool-use-agent", repository.root, text = "Fix it $DASH now.", id = "a")

        val hook = dispatcher(session = true).handle(brief)

        assertThat(decision(hook)).isNull()
        assertThat(context(hook)).contains("(no-typographic-characters)")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `asks once about each passage of a reply that names a later time, under the limits of the Stop guard`(
        client: String
    ) {
        configure("[session]\ndeferred-work = true\n")
        val stop = { text: String, active: Boolean ->
            val event = Events.parse(client, "stop", repository.root, text = text, active = active)
            dispatcher(session = true).handle(event)
        }

        val first = stop("Done.\n\nThe docs follow $LATER.", false)
        val answer = stop("No passage leaves work of my task.", true)
        val again = stop("Done.\n\nThe docs follow $LATER.\n\nThe docs wait for your word.", true)
        val other = stop("The tests follow $LATER.", true)
        val third = stop("The index follows $LATER.", true)
        val limit = stop("The sitemap follows $LATER.", true)
        val dash = stop("Done $DASH the gate holds.", false)

        assertThat(output(first)["decision"]).isEqualTo("block")
        assertThat(output(first)["reason"].toString())
            .contains("- \"The docs follow $LATER.\"", REPLY_END, "<!-- code-slop: allow no-deferred-work <reason> -->")
            .doesNotContain(REPORT_END, "(no-deferred-work: T)")
        assertThat(listOf(answer, again, dash, prompt(client))).containsOnly(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(output(other)["reason"].toString()).contains("The tests follow").doesNotContain("The docs follow")
        assertThat(output(third)["decision"]).isEqualTo("block")
        assertThat(output(limit).keys).containsExactly("systemMessage")
        assertThat(output(limit)["systemMessage"].toString()).contains(REPLY_LIMIT, "The sitemap follows")
    }

    @Test
    fun `notes the other findings of a reply at the next prompt, and not the passages that it asked about`() {
        configure("[session]\nreplies = true\ndeferred-work = true\n")
        val event = Events.parse("claude", "stop", repository.root, text = "The gate is $LATER.")

        val stop = dispatcher(session = true).handle(event)
        val note = context(prompt())

        assertThat(output(stop)["decision"]).isEqualTo("block")
        assertThat(note).contains("(no-figurative-jargon) on line 1").doesNotContain("no-deferred-work")
    }

    @Test
    fun `asks only about the passages of a report of a Codex subagent where the reports are off`() {
        configure("[session]\ndeferred-work = true\n")
        val stop = { text: String ->
            dispatcher(session = true).handle(Events.parse("codex", "subagent-stop", repository.root, text = text))
        }

        val dash = stop("Done $DASH all.")
        val later = stop("Done $DASH the docs follow $LATER.")

        assertThat(dash).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(output(later)["decision"]).isEqualTo("block")
        assertThat(output(later)["reason"].toString())
            .contains("- \"Done $DASH the docs follow $LATER.\"", REPORT_END, "allow no-deferred-work")
            .doesNotContain("(no-typographic-characters)")
    }

    @Test
    fun `asks about the passages of a report of a Codex subagent beside the findings of the reports`() {
        configure("[session]\nreports = true\ndeferred-work = true\n")
        val event = Events.parse("codex", "subagent-stop", repository.root, text = "Done $DASH the docs follow $LATER.")

        val reason = output(dispatcher(session = true).handle(event))["reason"].toString()

        assertThat(reason).contains("(no-typographic-characters)", "- \"Done $DASH the docs follow $LATER.\"")
    }

    @ParameterizedTest
    @ValueSource(strings = ["deferred-work = true\n", "reports = true\ndeferred-work = true\n"])
    fun `refuses the report of a Claude Code subagent with a question, beside the rules of reports`(parts: String) {
        configure("[session]\n$parts")
        val report = { text: String, id: String ->
            dispatcher(session = true).handle(
                Events.parse("claude", "pre-tool-use-subagent-handback", repository.root, text = text, id = id)
            )
        }

        val later = report("Done $DASH the docs follow $LATER.", "a")
        val answered = report("Done $DASH the docs follow $LATER.\n\nNo passage leaves work of my task.", "b")
        val plain = report("Done, the docs follow $LATER.", "c")

        assertThat(decision(later)).isEqualTo("deny")
        assertThat(reason(later)).contains("- \"Done $DASH the docs follow $LATER.\"", REPORT_END)
        assertThat(reason(later).contains("(no-typographic-characters)")).isEqualTo("reports" in parts)
        assertThat(answered.stdout).doesNotContain("deny", REPORT_END)
        assertThat(reason(plain)).contains("- \"Done, the docs follow $LATER.\"")
    }

    @Test
    fun `lets the report of a Claude Code subagent go at the limit, and names its passages for the user`() {
        configure("[hook]\nstop-blocks = 1\n[session]\ndeferred-work = true\n")
        val report = { text: String, id: String ->
            dispatcher(session = true).handle(
                Events.parse("claude", "pre-tool-use-subagent-handback", repository.root, text = text, id = id)
            )
        }

        val first = report("The docs follow $LATER.", "a")
        val second = report("The tests follow $LATER.", "b")

        assertThat(decision(first)).isEqualTo("deny")
        assertThat(decision(second)).isNull()
        assertThat(output(second)["systemMessage"].toString())
            .contains(REPORT_LIMIT, "The tests follow")
            .doesNotContain("turn")
    }

    @Test
    fun `asks a report for the whole report again with each of the three answers`() {
        configure("[session]\ndeferred-work = true\n")
        val event = Events.parse("claude", "pre-tool-use-subagent-handback", repository.root, text = "Docs $LATER.")

        val sentences = reason(dispatcher(session = true).handle(event)).split(". ")

        assertThat(sentences.single { REPORT_END in it }).doesNotContain("If no passage")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `skips a passage that names a reason in the answer to the question, and asks about it before`(client: String) {
        configure("[session]\ndeferred-work = true\n")
        val stop = { text: String, active: Boolean ->
            val event = Events.parse(client, "stop", repository.root, text = text, active = active)
            dispatcher(session = true).handle(event)
        }

        val first = stop("The docs follow $LATER.", false)
        val answer = stop("The push follows $LATER, since it $REASON your word.", true)
        val reason = stop("The tests follow $LATER, since the run $REASON CI.", false)

        assertThat(output(first)["decision"]).isEqualTo("block")
        assertThat(answer).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(output(reason)["reason"].toString()).contains("The tests follow")
    }

    @Test
    fun `keeps the findings of a reply in the note when the answer to the question has none`() {
        configure("[session]\nreplies = true\ndeferred-work = true\n")
        val stop = { text: String, active: Boolean ->
            dispatcher(session = true).handle(
                Events.parse("claude", "stop", repository.root, text = text, active = active)
            )
        }

        stop("The gate is green.\n\nThe docs follow $LATER.", false)
        stop("No passage leaves work of my task.", true)
        val note = context(prompt())

        assertThat(note).contains("(no-figurative-jargon) on line 1")
    }

    private companion object {
        const val DASH = "—"
        const val LATER = "later"
        const val REASON = "waits for"

        // ADR-019 the last words of the question about a reply and about a report, and the words that name the reply
        // and the report in the note to the user at the limit
        const val REPLY_END = "say so in one line, and end the turn"
        const val REPORT_END = "give the whole report again"
        const val REPLY_LIMIT = "the reply of the agent"
        const val REPORT_LIMIT = "a subagent handed back its report"
        const val RECORDED_CODEX_AGENT = "01a21ec6-61ff-70f3-ba5f-bc54daf7e7e1"
    }
}
