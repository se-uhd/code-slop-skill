package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.Git
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The POSIX launcher of the plugin, which filters the events before it starts the JVM. */
class LauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path
            .of(
                System.getProperty("user.dir")
            ).parent
            .resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    private fun run(
        event: String,
        environment: Map<String, String?> = emptyMap(),
        args: List<String> = emptyList(),
        config: String? = null,
        working: String? = null,
        record: String? = null,
        withoutRunner: Boolean = false,
        unguarded: Boolean = true
    ): Pair<Int, String> {
        val repository = Repository(Files.createTempDirectory(work, "repo"))
        repository.write("README.md", "x\n")
        config?.let { repository.write("code-slop.toml", it) }
        repository.commit()
        working?.let { repository.write("code-slop.toml", it) }
        record?.let { repository.write(".git/code-slop/session-s.json", it) }
        // ADR-016 the file in which the CLI records for the launcher at a prompt that the push guard applies nowhere
        if (unguarded) repository.write(".git/code-slop/session-default.unguarded", "")
        val copy = repository.root.resolve(".claude/hooks/code-slop-hook.sh")
        Files.createDirectories(copy.parent)
        Files.copy(launcher, copy)
        if (!withoutRunner) Files.copy(launcher.resolveSibling("code-slop.sh"), copy.resolveSibling("code-slop.sh"))
        val process = ProcessBuilder(listOf("sh", copy.toString()) + args).redirectErrorStream(true)
        process.environment()["CLAUDE_PROJECT_DIR"] = repository.root.toString()
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
        environment.forEach { (name, value) ->
            if (value == null) process.environment().remove(name) else process.environment()[name] = value
        }
        val started = process.start()
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
        return started.exitValue() to output
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"ls -la"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/image.png"}}""",
            """{"tool_name":"Edit","transcript_path":"/x/t.jsonl","tool_input":{"file_path":"/x/notes.txt"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/package.json"}}""",
            """{"tool_name":"Bash","tool_input":{"command":"ls"},"tool_response":{"stdout":"git commit"}}"""
        ]
    )
    fun `skips an event that no check needs without a word`(event: String) {
        assertThat(run(event)).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"Bash","tool_input":{"command":"git commit -m x"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/ATest.kt"}}""",
            """{"hook_event_name":"Stop","stop_hook_active":false}""",
            """{"hook_event_name":"UserPromptSubmit","prompt":"Fix the parser"}"""
        ]
    )
    fun `names the missing jar and exits with 1 for an event that a check needs`(event: String) {
        val (code, output) = run(event)

        assertThat(code).isEqualTo(1)
        assertThat(output).startsWith("code-slop:")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"tool_name":"edit","tool_input":{"path":"test/mail.test.mjs"}}""",
            """{"tool_name":"edit","tool_input":{"path":"@README.MD"}}""",
            """{"tool_name":"write","tool_input":{"path":"scripts/run.bash"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Add File: a.cjs\n+x\n"}}""",
            """{"tool_name":"Write","tool_input":{"file_path":"/x/.claude/code-slop/code-slop.toml"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Delete File: b.tsv\n"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"lib/mac-report.jq"}}""",
            """{"tool_name":"edit","tool_input":{"path":"systemd/seuhd-infra-notify-failure@.service"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Add File: a.timer\n+x\n"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/mise.toml"}}""",
            """{"tool_name":"edit","tool_input":{"path":"config/markdown/limits.yml"}}""",
            """{"tool_name":"Write","tool_input":{"file_path":"/x/mac/de.se-uhd.mac-agent.plist"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/tests/Dockerfile"}}""",
            """{"tool_name":"apply_patch","tool_input":{"command":"*** Begin Patch\n*** Add File: a.Dockerfile\n"}}""",
            """{"tool_name":"edit","tool_input":{"path":".shellcheckrc"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"/x/mac/newsyslog.conf"}}""",
            """{"tool_name":"Write","tool_input":{"file_path":"/etc/newsyslog.d/agent.conf"}}""",
            """{"tool_name":"Edit","tool_input":{"file_path":"scripts/ports.awk"}}""",
            """{"tool_name":"Write","tool_input":{"file_path":"lib/Report.pm"}}""",
            """{"tool_name":"edit","tool_input":{"path":"scripts/trim.sed"}}"""
        ]
    )
    fun `passes an edit of every file type that a check reads`(event: String) {
        assertThat(run(event).second).startsWith("code-slop:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `passes an edit of a script without an extension, and skips a file without an extension and a shebang`(
        client: String
    ) {
        Files.createDirectories(work.resolve("bin"))
        Files.writeString(work.resolve("bin/notify"), "#!/usr/bin/env bash\necho sent\n")
        Files.writeString(work.resolve("Makefile"), "all:\n\techo built\n")
        val name = if (client == "codex") "post-tool-use-apply-patch" else "post-tool-use-edit"

        val script = run(Events.text(client, name, work, file = "bin/notify"))
        val makefile = run(Events.text(client, name, work, file = "Makefile"))
        val absent = run(Events.text(client, name, work, file = "bin/absent"))

        assertThat(script.second).startsWith("code-slop:")
        assertThat(listOf(makefile, absent)).containsOnly(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"ls -la"}}""",
            """{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"git commit -m x"}}""",
            """{"hook_event_name":"PreToolUse","tool_name":"Agent","tool_input":{"prompt":"gh pr create"}}"""
        ]
    )
    fun `skips a call before a tool that does not post a text`(event: String) {
        assertThat(run(event)).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"gh pr create --body x"}}""",
            """{"hook_event_name":"PreToolUse","tool_name":"bash","tool_input":{"command":"cd a; x/gh issue edit"}}""",
            """{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"glab mr note 1 -m x"}}"""
        ]
    )
    fun `passes a call before a tool that posts a text`(event: String) {
        assertThat(run(event).second).startsWith("code-slop:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["Bash", "bash", "PowerShell", "powershell", "Monitor", "monitor"])
    fun `reads each spelling of the shell tools before a call`(tool: String) {
        val post = """{"hook_event_name":"PreToolUse","tool_name":"$tool","tool_input":{"command":"gh pr create"}}"""
        val list = """{"hook_event_name":"PreToolUse","tool_name":"$tool","tool_input":{"command":"ls -la"}}"""

        assertThat(run(post).second).startsWith("code-slop:")
        assertThat(run(list)).isEqualTo(0 to "")
    }

    private fun shell(command: String): String =
        Json.write(
            mapOf(
                "hook_event_name" to "PreToolUse",
                "tool_name" to "Bash",
                "tool_input" to mapOf("command" to command)
            )
        )

    @Test
    fun `asks about a shell command without a CLI and a prompt only where a configuration names review`() {
        val required = run(shell("ls -la"), config = "[review]\nrequired = true\n", unguarded = false)
        val quoted = run(shell("ls -la"), config = "['review']\nrequired = true\n", unguarded = false)
        val other = run(shell("ls -la"), config = "[hook]\nstop = true\n", unguarded = false)
        val none = run(shell("ls -la"), unguarded = false)

        assertThat(listOf(required, quoted)).allSatisfy { (code, output) ->
            assertThat(code).isEqualTo(0)
            assertThat(output).contains("\"permissionDecision\":\"ask\"")
        }
        assertThat(listOf(other, none)).containsOnly(0 to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["Bash", "PowerShell", "Monitor", "bash", "powershell"])
    fun `checks what a shell command changed without a CLI and a prompt only where a configuration names review`(
        tool: String
    ) {
        val event = """{"hook_event_name":"PostToolUse","tool_name":"$tool","tool_input":{"command":"ls"}}"""

        val required = run(event, config = "[review]\nrequired = true\n", unguarded = false)
        val other = run(event, config = "[hook]\nstop = true\n", unguarded = false)

        assertThat(required.first).isEqualTo(1)
        assertThat(required.second).startsWith("code-slop:")
        assertThat(other).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git push -o ci.skip origin main",
            "grep -rn github.com ghq",
            "GH_TOKEN=x make release",
            "curl -s https://example.com/x.json"
        ]
    )
    fun `skips a shell command that does not name a tool that posts`(command: String) {
        assertThat(run(shell(command))).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "timeout 60 gh pr comment 1 --body x",
            "\"gh\" pr create",
            "g\\h pr create",
            "gh\tpr create",
            "gh \\\n  pr create",
            $$"x=1; $GH pr comment 1",
            "git -c push.pushOption=merge_request.title=x push",
            "git -C a push -o merge_request.title=x",
            "curl -X POST https://api.github.com/repos/o/r/issues",
            "cat x | xargs glab mr note 1 -m"
        ]
    )
    fun `passes a shell command that posts a text in each form`(command: String) {
        assertThat(run(shell(command)).second).startsWith("code-slop:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "[session]\nbriefs = false\n", "[hook]\nreplies = true\n# replies = true\n"])
    fun `does nothing with --session in a turn whose record does not switch a part of the session on`(config: String) {
        val events =
            listOf(
                """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}""",
                """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"Agent","tool_input":{"prompt":"x"}}"""
            )

        val results = events.map { run(it, args = listOf("--session"), config = config, record = """{"checks":[]}""") }

        assertThat(results).containsOnly(0 to "")
    }

    @Test
    fun `does nothing with --session without a record in a repository without a configuration`() {
        val events =
            listOf(
                """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}""",
                """{"hook_event_name":"UserPromptSubmit","session_id":"s"}""",
                """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"Agent","tool_input":{"prompt":"x"}}"""
            )

        assertThat(events.map { run(it, args = listOf("--session")) }).containsOnly(0 to "")
    }

    @Test
    fun `passes an event of the session with --session where code-slop toml switches a part on`() {
        val config = "[session]\nreplies = true\n"
        val stop = """{"hook_event_name":"Stop","last_assistant_message":"x"}"""
        val edit = """{"hook_event_name":"PostToolUse","tool_name":"Edit","tool_input":{"file_path":"a.kt"}}"""

        assertThat(run(stop, args = listOf("--session"), config = config).second).startsWith("code-slop:")
        assertThat(run(edit, args = listOf("--session"), config = config)).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "[session]\nreplies = true\n",
            "[ \"session\" ]\n\"briefs\" = true\n",
            "['session']\n'replies' = true\n",
            "session.reports = true\n",
            "session = { briefs = true }\n",
            "[session]\ndeferred-work = true\n",
            "[session]\nbriefs = false\n"
        ]
    )
    fun `passes an event of the session with --session without a record wherever HEAD holds a configuration`(
        config: String
    ) {
        val stop = """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}"""

        assertThat(run(stop, args = listOf("--session"), config = config).second).startsWith("code-slop:")
    }

    @Test
    fun `skips an event of the session for a part that only the working tree switches on`() {
        val stop = """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}"""

        val result = run(stop, args = listOf("--session"), working = "[session]\nreplies = true\n")

        assertThat(result).isEqualTo(0 to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["replies", "deferred-work"])
    fun `keeps the parts of the record of the turn after HEAD switches them off`(part: String) {
        val stop = """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}"""
        val record = """{"checks":["$part"]}"""

        val result = run(stop, args = listOf("--session"), config = "[session]\n$part = false\n", record = record)

        assertThat(result.second).startsWith("code-slop:")
    }

    @Test
    fun `skips an event of the session in a turn whose record does not switch a part on, and reads HEAD at a prompt`() {
        val stop = """{"hook_event_name":"Stop","session_id":"s","last_assistant_message":"x"}"""
        val prompt = """{"hook_event_name":"UserPromptSubmit","session_id":"s"}"""
        val config = "[session]\nreplies = true\n"
        val record = """{"checks":[]}"""

        val atStop = run(stop, args = listOf("--session"), config = config, record = record)
        val atPrompt =
            listOf(config, "['session']\nreplies = true\n", "[\"s\\u0065ssion\"]\nreplies = true\n").map {
                run(prompt, args = listOf("--session"), config = it, record = record)
            }
        val elsewhere = run(prompt, args = listOf("--session"), config = "[hook]\nstop = true\n", record = record)

        assertThat(listOf(atStop, elsewhere)).containsOnly(0 to "")
        assertThat(atPrompt.map { it.second }).allMatch { it.startsWith("code-slop:") }
    }

    @Test
    fun `passes the call of another tool only where the turn switches post-tools on`() {
        val call = """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"mcp__chat__post","tool_input":{}}"""
        val tools = "[hook]\nposts = true\npost-tools = [{ name = \"mcp__chat__post\" }]\n"

        val committed = run(call, config = tools)
        val recordedOff = run(call, config = tools, record = """{"checks":["posts"]}""")
        val recordedOn = run(call, config = "[hook]\nposts = true\n", record = """{"checks":["posts","post-tools"]}""")
        val none = run(call)

        assertThat(listOf(committed, recordedOn).map { it.second }).allMatch { it.startsWith("code-slop:") }
        assertThat(listOf(recordedOff, none)).containsOnly(0 to "")
    }

    @Test
    fun `passes the start and the end of a subagent where the turn requires review records or HEAD decides`() {
        val start = """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"Agent","tool_input":{}}"""
        val end = """{"hook_event_name":"PostToolUse","session_id":"s","tool_name":"Agent","tool_response":{}}"""
        val handback = """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"SubagentHandback"}"""
        val message = """{"hook_event_name":"PreToolUse","session_id":"s","tool_name":"SendMessage"}"""
        val required = "[review]\nrequired = true\n"

        val committed = listOf(start, end, handback, message).map { run(it, config = "review = { required = true }\n") }
        val quoted =
            listOf("['review']\nrequired = true\n", "[review]\n'required' = true\n").map {
                run(start, config = it)
            }
        val recordedOn = run(start, record = """{"checks":["review"]}""")
        val recordedOff = run(end, config = required, record = """{"checks":["briefs"]}""")
        val none = run(start)

        assertThat(
            buildList {
                addAll(committed)
                addAll(quoted)
                add(recordedOn)
            }.map { it.second }
        ).allMatch { it.startsWith("code-slop:") }
        assertThat(listOf(recordedOff, none)).containsOnly(0 to "")
    }

    @Test
    fun `keeps LF in the shell scripts of this repository on a checkout that converts line endings`() {
        val scripts =
            listOf(
                "plugins/code-slop/hooks/code-slop-hook.sh",
                "plugins/code-slop/hooks/code-slop.sh",
                ".claude/hooks/code-slop-hook.sh",
                ".githooks/commit-msg",
                "scripts/check-models.sh"
            )
        val root = launcher.parent.parent.parent.parent

        val attributes = Git.run(root, "check-attr", "eol", "--", *scripts.toTypedArray()).orEmpty().lines()

        assertThat(attributes).hasSize(scripts.size).allMatch { it.endsWith(": eol: lf") }
    }

    @Test
    fun `lists the extensions of every language adapter`() {
        val listed = Regex("""extensions='([^']*)'""").find(launcher.toFile().readText())?.groupValues?.get(1)

        assertThat(listed?.split('|')).containsExactlyInAnyOrderElementsOf(
            buildList {
                addAll(Languages.all.flatMap { it.extensions })
                add("md")
                add("tsv")
            }
        )
    }

    @Test
    fun `lists a pattern for the file names of every language adapter`() {
        val names = Regex("""names='([^']*)'""").find(launcher.toFile().readText())?.groupValues?.get(1)
        val listed = Regex("($names)$")
        val examples =
            Languages.all.flatMap { language ->
                language.fileNames.map { it.replace("**/", "a/").replace("*", "x") }
            }

        assertThat(examples).isNotEmpty().allMatch { listed.containsMatchIn("/x/$it") }
    }

    @Test
    fun `skips a large event in linear time`() {
        val text = "See https://github.com/se-uhd/code-slop-skill for the details.\\n".repeat(LARGE)
        val event = """{"tool_name":"Edit","tool_input":{"file_path":"a.txt"},"tool_response":{"file":"$text"}}"""
        val started = System.nanoTime()

        val result = run(event)

        assertThat(result).isEqualTo(0 to "")
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(TIMEOUT / 3))
    }

    private fun fake(
        name: String,
        output: String,
        code: Int
    ): Path {
        val script = work.resolve("fake-bin/$name")
        Files.createDirectories(script.parent)
        Files.writeString(script, "#!/bin/sh\nprintf '%s\\n' '$output' >&2\nexit $code\n")
        script.toFile().setExecutable(true)
        return script
    }

    private fun fakeEnvironment(javaHome: Path?): Map<String, String?> =
        mapOf(
            "PATH" to "${work.resolve("fake-bin")}:/usr/bin:/bin",
            "JAVA_HOME" to javaHome?.toString(),
            "CODE_SLOP_JAR" to Files.writeString(work.resolve("code-slop-cli-x.jar"), "jar").toString()
        )

    @Test
    fun `turns a Java that is too old for the jar into a note and exit code 1`() {
        fake("java", "java.lang.UnsupportedClassVersionError: class file version 61.0", 1)

        val (code, output) = run(STOP, fakeEnvironment(javaHome = null))

        assertThat(code).isEqualTo(1)
        assertThat(output).startsWith("code-slop:").contains("Java 17")
    }

    @Test
    fun `names the missing runner and exits with 1, also with --session`() {
        val config = "[session]\nreplies = true\n"

        val results =
            listOf(emptyList(), listOf("--session")).map { args ->
                run(STOP, args = args, config = config, withoutRunner = true)
            }

        assertThat(results).allSatisfy { (code, output) ->
            assertThat(code).isEqualTo(1)
            assertThat(output).startsWith("code-slop:").contains("code-slop.sh")
        }
    }

    @Test
    fun `runs the Java of mise before the one of JAVA_HOME`() {
        val good = fake("java-25", "the Java of mise", 0)
        Files.writeString(work.resolve("fake-bin/mise"), "#!/bin/sh\n[ \"$1 $2\" = \"which java\" ] && echo $good\n")
        work.resolve("fake-bin/mise").toFile().setExecutable(true)
        val old = fake("old/bin/java", "java.lang.UnsupportedClassVersionError: class file version 69.0", 1)

        val (code, output) = run(STOP, fakeEnvironment(javaHome = old.parent.parent))

        assertThat(code).isEqualTo(0)
        assertThat(output).contains("the Java of mise")
    }

    private companion object {
        const val TIMEOUT = 30L
        const val LARGE = 40_000
        const val STOP = """{"hook_event_name":"Stop","stop_hook_active":false}"""
    }
}
