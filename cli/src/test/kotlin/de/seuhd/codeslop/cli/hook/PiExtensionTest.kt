package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * The pi extension, run by Node through `src/test/resources/pi/harness.mjs` against a fake launcher that records the
 * events that it receives. Node comes from the PATH, or from the mise install directory when an IDE starts the build.
 */
class PiExtensionTest {
    @TempDir
    lateinit var work: Path

    private val repository: Path = Path.of(System.getProperty("user.dir")).parent
    private val extension: Path = repository.resolve("plugins/code-slop/hooks/pi-extension.ts")

    private data class Run(
        val results: List<Map<*, *>>,
        val events: List<Map<*, *>>,
        val sessionEvents: List<Map<*, *>> = emptyList(),
        val jars: List<String> = emptyList()
    )

    private fun run(
        vararg steps: String,
        stop: String? = null,
        environment: Map<String, String> = emptyMap(),
        cwd: Path? = null
    ): Run {
        val dir = Files.createTempDirectory(work, "run")
        val copy = Files.copy(extension, dir.resolve("code-slop.ts"))
        val harness = copy(dir, "harness.mjs")
        val launcher = copy(dir, "fake-launcher.sh")
        val log = dir.resolve("events.log")
        val stepsFile = Files.writeString(dir.resolve("steps.json"), steps.joinToString(",", "[", "]"))
        val process =
            ProcessBuilder(node, harness.toString(), copy.toString(), (cwd ?: dir).toString(), stepsFile.toString())
        process.environment().remove("CODE_SLOP_JAR")
        process.environment().putAll(
            mapOf("CODE_SLOP_HOOK" to launcher.toString(), "FAKE_LOG" to log.toString()) + environment
        )
        stop?.let { process.environment()["FAKE_STOP"] = Files.writeString(dir.resolve("stop.json"), it).toString() }
        val started = process.redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS) && started.exitValue() == 0) { "harness failed: $output" }
        val events = if (Files.exists(log)) Files.readAllLines(log) else emptyList()
        val session = dir.resolve("events.log.session")
        val sessionEvents = if (Files.exists(session)) Files.readAllLines(session) else emptyList()
        val jars = dir.resolve("events.log.jar")
        return Run(
            output.lines().filter { it.isNotBlank() }.map(::parse),
            events.map(::parse),
            sessionEvents.map(::parse),
            if (Files.exists(jars)) Files.readAllLines(jars) else emptyList()
        )
    }

    private fun parse(line: String): Map<*, *> = Json.parse(line) as Map<*, *>

    private fun copy(
        dir: Path,
        name: String
    ): Path {
        val target = dir.resolve(name)
        PiExtensionTest::class.java.getResourceAsStream("/pi/$name")!!.use { Files.copy(it, target) }
        return target
    }

    private fun toolResult(tool: String = "edit") =
        """{"on":"tool_result","event":{"toolName":"$tool","input":{"path":"a.kt"},"content":[],"isError":false}}"""

    @Test
    fun `passes the session to the launcher with each tool call`() {
        val events = run(toolResult()).events

        assertThat(events.single()["session_id"]).isEqualTo("pi-1")
        assertThat(events.single()["tool_name"]).isEqualTo("edit")
    }

    @Test
    fun `sends the launcher an event when the user starts a turn`() {
        val events = run("""{"on":"input","event":{"text":"Fix it","source":"interactive"}}""").events

        assertThat(events.single()["hook_event_name"]).isEqualTo("UserPromptSubmit")
        assertThat(events.single()["session_id"]).isEqualTo("pi-1")
    }

    @Test
    fun `keeps stop_hook_active until the user sends input, also when another extension continues the run`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val block = """{"decision":"block","reason":"fix the test"}"""
        val steps =
            listOf(
                settle,
                settle,
                """{"on":"input","event":{"text":"go on","source":"extension"}}""",
                settle,
                """{"on":"input","event":{"text":"next","source":"interactive"}}""",
                settle
            )

        val events = run(*steps.toTypedArray(), stop = "$block\n\n\n\n").events

        assertThat(events.filter { it["hook_event_name"] == "Stop" }.map { it["stop_hook_active"] })
            .containsExactly(false, true, true, false)
    }

    @Test
    fun `gives up on a launcher that runs longer than the timeout`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val started = System.nanoTime()

        val results =
            run(
                settle,
                environment = mapOf("FAKE_SLEEP" to "10", "CODE_SLOP_HOOK_TIMEOUT_MS" to "500")
            ).results

        assertThat(results.single()["result"]).isNull()
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(SLOW))
    }

    @Test
    fun `runs the launcher when only git is on the PATH, as Git for Windows sets it`() {
        val gitOnly = Files.createDirectories(work.resolve("git-only"))
        Files.createSymbolicLink(gitOnly.resolve("git"), Path.of(Git.executable))

        val events = run(toolResult(), environment = mapOf("PATH" to gitOnly.toString())).events

        assertThat(events).hasSize(1)
    }

    @Test
    fun `lets a call run without a launcher when Git is not on the PATH`() {
        val empty = Files.createDirectories(work.resolve("no-git"))

        val run = run(toolResult(), environment = mapOf("CODE_SLOP_HOOK" to "", "PATH" to empty.toString()))

        assertThat(run.results.map { it["on"] }).containsExactly("tool_result")
        assertThat(run.events).isEmpty()
    }

    private fun repositoryWithLauncher(
        name: String,
        path: String
    ): Path {
        val root = Repository(work.resolve(name)).root
        val launcher = root.resolve(path)
        Files.createDirectories(launcher.parent)
        PiExtensionTest::class.java.getResourceAsStream("/pi/fake-launcher.sh")!!.use { Files.copy(it, launcher) }
        return root
    }

    @Test
    fun `runs the launcher of the repository with the environment of pi, also in a checkout of code-slop`() {
        val checkout = repositoryWithLauncher("checkout", ".claude/hooks/code-slop-hook.sh")
        Files.createDirectories(checkout.resolve("plugins/code-slop/hooks"))
        Files.writeString(checkout.resolve("plugins/code-slop/hooks/code-slop.sh"), "#!/bin/sh\n")
        Files.createDirectories(checkout.resolve("cli"))
        val plugin = repositoryWithLauncher("plugin", "plugins/code-slop/hooks/code-slop-hook.sh")
        val found = mapOf("CODE_SLOP_HOOK" to "")

        val own = run(toolResult(), environment = found, cwd = checkout).jars
        val named = run(toolResult(), environment = found + ("CODE_SLOP_JAR" to "/opt/jars"), cwd = checkout).jars
        val pluginOnly = run(toolResult(), environment = found, cwd = plugin)

        assertThat(own).containsOnly("")
        assertThat(named).containsOnly("/opt/jars")
        assertThat(pluginOnly.events).isEmpty()
    }

    @Test
    fun `asks before a shell command or an edit without the launcher where the guard ran, and refuses without a UI`() {
        val guarded = Repository(work.resolve("guarded")).apply { write(".git/code-slop/guard", "") }.root
        val plain = Repository(work.resolve("plain")).root
        val calls =
            listOf(
                toolCall("bash", "{\"command\":\"git push origin old\"}"),
                toolCall("edit", "{\"path\":\"a.kt\"}"),
                toolCall("mcp__chat__post_message", "{\"text\":\"x\"}")
            ).toTypedArray()
        val missing = mapOf("CODE_SLOP_HOOK" to "")
        val blocks = { run: Run -> run.results.map { (it["result"] as? Map<*, *>)?.get("block") } }

        val declined = run(*calls, environment = missing + ("FAKE_CONFIRM" to "no"), cwd = guarded)
        val accepted = run(*calls, environment = missing + ("FAKE_CONFIRM" to "yes"), cwd = guarded)
        val headless = run(*calls, environment = missing + ("FAKE_NO_UI" to "yes"), cwd = guarded)
        val elsewhere = run(*calls, environment = missing + ("FAKE_CONFIRM" to "no"), cwd = plain)

        assertThat(blocks(declined)).containsExactly(true, true, null)
        assertThat(blocks(accepted)).containsOnlyNulls()
        assertThat(blocks(headless)).containsExactly(true, true, null)
        assertThat(blocks(elsewhere)).containsOnlyNulls()
        assertThat(elsewhere.results.flatMap { it["notes"] as List<*> }).isEmpty()
    }

    @Test
    fun `passes a call of the powershell tool to the launcher`() {
        val events = run(toolResult("powershell")).events

        assertThat(events.single()["tool_name"]).isEqualTo("powershell")
    }

    private fun toolCall(
        tool: String = "bash",
        input: String = "{\"command\":\"gh pr create --body x\"}"
    ) = """{"on":"tool_call","event":{"toolName":"$tool","toolCallId":"c-1","input":$input}}"""

    private fun result(tool: String = "bash") =
        """{"on":"tool_result","event":{"toolName":"$tool","toolCallId":"c-1","input":{},""" +
            """"content":[],"isError":false}}"""

    private fun pre(
        decision: String,
        reason: String = "R1"
    ) = """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"$decision",""" +
        """"permissionDecisionReason":"$reason"}}"""

    @Test
    fun `blocks a call that the hook refuses before it runs, with the reason`() {
        val run = run(toolCall(), environment = mapOf("FAKE_PRE" to pre("deny")))

        assertThat(run.results.single()["result"]).isEqualTo(
            mapOf(
                "block" to true,
                "reason" to "R1"
            )
        )
        assertThat(run.events.single()["hook_event_name"]).isEqualTo("PreToolUse")
        assertThat(run.events.single()["tool_use_id"]).isEqualTo("c-1")
        assertThat(run.events.single()["client"]).isEqualTo("pi")
        assertThat(run.events.single()["has_ui"]).isEqualTo(true)
    }

    @Test
    fun `asks the user about a text that the agent sends again, and blocks it when the user declines`() {
        val no = run(toolCall(), environment = mapOf("FAKE_PRE" to pre("ask"), "FAKE_CONFIRM" to "no")).results.single()
        val yes =
            run(
                toolCall(),
                environment = mapOf("FAKE_PRE" to pre("ask"), "FAKE_CONFIRM" to "yes")
            ).results.single()

        assertThat((no["result"] as Map<*, *>)["block"]).isEqualTo(true)
        assertThat((no["result"] as Map<*, *>)["reason"].toString()).startsWith("The user did not let the call run.")
        assertThat(no["notes"] as List<*>).singleElement().asString().startsWith("confirm: R1")
        assertThat(yes["result"]).isNull()
    }

    private fun question(reason: String): String =
        Json.write(
            mapOf(
                "hookSpecificOutput" to
                    mapOf(
                        "hookEventName" to "PreToolUse",
                        "permissionDecision" to "ask",
                        "permissionDecisionReason" to reason
                    )
            )
        )

    @Test
    fun `runs a text that the text guard lets through without a UI, and adds the note to its result`() {
        val findings = TextFindings(blocking = listOf(Violation("gh pr create --body", 1, "uses a typed dash")))
        val texts = listOf(Text("gh pr create --body", "A body."))
        val guard = TextGuard(Session(work, "pi-1"), 0, "E1")
        val again = guard.decide(SessionText.POST, texts, findings, "pi", "c-1", canAsk = false)
        val headless = mapOf("FAKE_PRE" to HookOutput.beforeTool(again).stdout, "FAKE_NO_UI" to "yes")
        val passed = run(toolCall(), result(), environment = headless)
        val note = """{"hookSpecificOutput":{"hookEventName":"PreToolUse","additionalContext":"code-slop: a note"}}"""
        val noted = run(toolCall(), result(), environment = mapOf("FAKE_PRE" to note))

        assertThat(passed.events.first()["has_ui"]).isEqualTo(false)
        assertThat(passed.results.first()["result"]).isNull()
        assertThat(passed.results.last()["result"].toString()).contains("gh pr create --body:1: uses a typed dash")
        assertThat(noted.results.last()["result"].toString()).contains("code-slop: a note")
    }

    @Test
    fun `blocks a question without a UI with its reason, since no one could be asked`() {
        val call = toolCall("bash", "{\"command\":\"git config core.fsmonitor x\"}")
        val headless = mapOf("FAKE_PRE" to question("R1"), "FAKE_NO_UI" to "yes")

        val result = run(call, environment = headless).results.single()

        assertThat(result["result"]).isEqualTo(mapOf("block" to true, "reason" to "R1"))
    }

    @Test
    fun `passes the call of a tool that pi does not build in to the launcher, which may post a text`() {
        val calls = listOf(toolCall("mcp__chat__post_message", "{\"text\":\"x\"}"), toolCall("grep", "{}"))
        val run = run(*calls.toTypedArray(), environment = mapOf("FAKE_PRE" to pre("deny")))

        assertThat(run.events.map { it["tool_name"] }).containsExactly("mcp__chat__post_message")
        assertThat(run.results.map { (it["result"] as? Map<*, *>)?.get("block") }).containsExactly(true, null)
    }

    @Test
    fun `passes an edit and a write to the launcher before the call, which guards the review records`() {
        val calls = listOf(toolCall("edit", "{\"path\":\".git/code-slop/x\"}"), toolCall("write", "{\"path\":\"a\"}"))

        val run = run(*calls.toTypedArray(), environment = mapOf("FAKE_PRE" to pre("deny")))

        assertThat(run.events.map { it["tool_name"] }).containsExactly("edit", "write")
        assertThat(run.results.map { (it["result"] as? Map<*, *>)?.get("block") }).containsExactly(true, true)
    }

    @Test
    fun `shows the user the message of the hook at the end of a run, also beside a block`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val stop = """{"decision":"block","reason":"fix the test","systemMessage":"code-slop: push the branch"}"""

        val result = run(settle, stop = "$stop\n").results.single()

        assertThat((result["result"] as Map<*, *>)["continue"]).isEqualTo(true)
        assertThat(result["notes"] as List<*>).containsExactly("warning: code-slop: push the branch")
    }

    @Test
    fun `continues the run on a block of the launcher with --session, also beside a block of the hook`() {
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val session = mapOf("FAKE_SESSION" to """{"decision":"block","reason":"name the reason"}""")
        val stop = """{"decision":"block","reason":"fix the test"}""" + "\n"

        val alone = run(settle, settle, environment = session)
        val both = run(settle, stop = stop, environment = session).results.single()

        assertThat((alone.results.first()["result"] as Map<*, *>)["continue"]).isEqualTo(true)
        assertThat(alone.sessionEvents.map { it["stop_hook_active"] }).containsExactly(false, true)
        assertThat(both["result"].toString()).contains("fix the test", "name the reason")
    }

    @Test
    fun `shows the user the message of the hook before a call, such as about a text that went through`() {
        val message = """{"systemMessage":"code-slop: a report went through"}"""

        val notes = run(toolCall(), environment = mapOf("FAKE_PRE" to message)).results.single()["notes"] as List<*>

        assertThat(notes).containsExactly("warning: code-slop: a report went through")
    }

    @Test
    fun `shows the user the message of the hook after a call, such as about a push without a review record`() {
        val note = "code-slop: a push moved refs/remotes/origin/main without a review record"
        val post =
            """{"hookSpecificOutput":{"hookEventName":"PostToolUse","additionalContext":"$note"},""" +
                """"systemMessage":"$note"}"""

        val result = run(toolResult("bash"), environment = mapOf("FAKE_POST" to post)).results.single()

        assertThat(result["notes"] as List<*>).containsExactly("warning: $note")
        assertThat(result["result"].toString()).contains(note)
    }

    @Test
    fun `passes a brief of a subagent tool to the launcher with --session and no other call`() {
        val agent = run(toolCall("Agent", "{\"prompt\":\"Fix it\",\"description\":\"x\"}"), toolCall("read", "{}"))

        assertThat(agent.events).isEmpty()
        assertThat(agent.sessionEvents.single()["tool_name"]).isEqualTo("Agent")
        assertThat(agent.sessionEvents.single()["tool_input"]).isEqualTo(
            mapOf(
                "prompt" to "Fix it",
                "description" to "x"
            )
        )
    }

    @Test
    fun `passes the last reply at the end of a run and adds the note of the next prompt before the run starts`() {
        val reply =
            """{"on":"message_end","event":{"message":{"role":"assistant",""" +
                """"content":[{"type":"text","text":"Done."}]}}}"""
        val tool = """{"on":"message_end","event":{"message":{"role":"toolResult","content":"output"}}}"""
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val input = """{"on":"input","event":{"text":"next","source":"interactive"}}"""
        val start = """{"on":"before_agent_start","event":{"messageType":"user","prompt":"next"}}"""
        val note =
            """{"hookSpecificOutput":{"hookEventName":"UserPromptSubmit",""" +
                """"additionalContext":"N1"}}"""

        val run = run(reply, tool, settle, input, start, start, environment = mapOf("FAKE_SESSION" to note))

        assertThat(run.events.first()["last_assistant_message"]).isEqualTo("Done.")
        assertThat(run.sessionEvents.map { it["hook_event_name"] }).containsExactly("Stop", "UserPromptSubmit")
        assertThat(run.sessionEvents.first()["last_assistant_message"]).isEqualTo("Done.")
        assertThat(run.results[4]["result"].toString()).contains("N1", "display=false")
        assertThat(run.results[5]["result"]).isNull()
    }

    @Test
    fun `forgets the last reply on input of the user, so that a turn without a text does not pass an earlier reply`() {
        val reply =
            """{"on":"message_end","event":{"message":{"role":"assistant",""" +
                """"content":[{"type":"text","text":"Left for later: the docs."}]}}}"""
        val tool =
            """{"on":"message_end","event":{"message":{"role":"assistant",""" +
                """"content":[{"type":"toolCall","name":"bash"}]}}}"""
        val settle = """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
        val extension = """{"on":"input","event":{"text":"go on","source":"extension"}}"""
        val user = """{"on":"input","event":{"text":"now run the tests","source":"interactive"}}"""

        val run = run(reply, settle, extension, settle, user, tool, settle)

        assertThat(run.sessionEvents.filter { it["hook_event_name"] == "Stop" }.map { it["last_assistant_message"] })
            .containsExactly("Left for later: the docs.", "Left for later: the docs.", null)
    }

    @Test
    fun `lets a call run when the hook before it runs longer than the timeout or does not print JSON`() {
        val slow = run(toolCall(), environment = mapOf("FAKE_SLEEP" to "10", "CODE_SLOP_HOOK_TIMEOUT_MS" to "500"))
        val malformed = run(toolCall(), environment = mapOf("FAKE_PRE" to "not json"))

        assertThat(slow.results.single()["result"]).isNull()
        assertThat(malformed.results.single()["result"]).isNull()
    }

    @Test
    fun `shows the user each run of the launcher that could not check, in every event`() {
        val note = "code-slop: no Java 17 or later was found, so the check did not run."
        val fail = mapOf("FAKE_FAIL" to note)
        val steps =
            listOf(
                """{"on":"input","event":{"text":"Fix it","source":"interactive"}}""",
                toolCall(),
                toolResult(),
                """{"on":"agent_before_settle","event":{"outcome":"completed","entries":[]}}"""
            )

        val results = run(*steps.toTypedArray(), environment = fail).results

        assertThat(results.map { it["notes"] as List<*> }).allSatisfy { notes ->
            assertThat(notes).isNotEmpty().allSatisfy { assertThat(it.toString()).isEqualTo("warning: $note") }
        }
    }

    @Test
    fun `is the extension that this repository loads`() {
        assertThat(repository.resolve(".pi/extensions/code-slop.ts")).hasSameTextualContentAs(extension)
    }

    private object Git {
        val executable: String by lazy {
            System
                .getenv("PATH")
                .orEmpty()
                .split(File.pathSeparator)
                .map { Path.of(it, "git") }
                .first { Files.isExecutable(it) }
                .toString()
        }
    }

    private companion object {
        const val TIMEOUT = 60L
        const val SLOW = 6L

        val node: String by lazy {
            val onPath =
                System
                    .getenv("PATH")
                    .orEmpty()
                    .split(File.pathSeparator)
                    .map { Path.of(it, "node") }
            val version =
                Regex("""^node = '([^']+)'""", RegexOption.MULTILINE)
                    .find(
                        Path
                            .of(System.getProperty("user.dir"))
                            .parent
                            .resolve("mise.toml")
                            .toFile()
                            .readText()
                    )?.groupValues
                    ?.get(1)
            val data = System.getenv("MISE_DATA_DIR") ?: "${System.getProperty("user.home")}/.local/share/mise"
            val installed = listOfNotNull(version?.let { Path.of(data, "installs", "node", it, "bin", "node") })
            (onPath + installed).firstOrNull { Files.isExecutable(it) }?.toString()
                ?: error("Node is missing. Run mise install.")
        }
    }
}
