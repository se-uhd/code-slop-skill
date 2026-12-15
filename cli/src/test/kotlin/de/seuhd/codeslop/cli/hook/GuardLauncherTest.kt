package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

/**
 * The launcher in a repository that requires review records (ADR 016), with the events of Claude Code, Codex, and pi.
 * It hands every shell command and every edit tool to the guard in the CLI, which `ShellGuardTest` covers, unless the
 * prompt marked the turn unguarded. When no CLI checks such a call, it asks the user. After a shell command, it starts
 * the JVM only when the hooks, a reflog below refs/remotes/, or a note changed.
 */
class GuardLauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    private val repository by lazy { project(work.resolve("repo")) }

    // ADR-016 a repository in dir that requires review records, with copies of the launcher and the runner in
    // .claude/hooks/, and with the ref storage format of Git
    private fun project(
        dir: Path,
        format: String = FILES
    ): Repository =
        Repository(dir).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            write("accept.sh", "#!/bin/sh\ncode-slop review-record --accepted r F1 \"a reason\" --maintainer\n")
                .toFile()
                .setExecutable(true)
            commit()
            git("remote", "add", "origin", "https://example.org/repo.git")
            val copy = root.resolve(".claude/hooks/code-slop-hook.sh")
            Files.createDirectories(copy.parent)
            Files.copy(launcher, copy)
            Files.copy(launcher.resolveSibling("code-slop.sh"), copy.resolveSibling("code-slop.sh"))
            if (format != FILES) git("refs", "migrate", "--ref-format=$format")
        }

    private fun launch(
        event: String,
        root: Path = repository.root,
        environment: Map<String, String> = emptyMap()
    ): String {
        val process = ProcessBuilder("sh", root.resolve(".claude/hooks/code-slop-hook.sh").toString())
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
        process.environment().putAll(environment)
        val started = process.redirectErrorStream(true).start()
        started.outputStream.use { it.write(event.toByteArray()) }
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS)) { output }
        return output
    }

    private fun shell(
        client: String,
        command: String
    ): String = launch(Events.text(client, "pre-tool-use-bash", repository.root, command = command))

    // ADR-016 the prompt of a turn, at which the CLI records for the launcher whether the push guard can apply
    private fun prompt(
        client: String,
        root: Path = repository.root
    ) {
        Dispatcher(root).handle(Events.parse(client, "user-prompt-submit", root))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `hands every shell command to the CLI where the guard applies, also through the upstream commit`(
        client: String
    ) {
        prompt(client)
        val plain = listOf("ls -la", "git status", "git push origin main").map { shell(client, it) }
        repository.git("update-ref", "refs/remotes/origin/feat", "HEAD")
        repository.git("branch", "-q", "--set-upstream-to", "origin/feat")
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt(client)
        val upstream = shell(client, "ls -la")

        assertThat(plain + upstream).allSatisfy { assertThat(it).contains("jar") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `does not start the JVM after a prompt where the guard applies nowhere, until the next prompt decides again`(
        client: String
    ) {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt(client)
        val unguarded = shell(client, "git push --no-verify origin main")
        repository.git("update-ref", "refs/remotes/origin/main", "HEAD~1")
        val fetched = shell(client, "ls -la")
        prompt(client)
        val next = shell(client, "ls -la")

        assertThat(listOf(unguarded, fetched)).containsOnly("")
        assertThat(next).contains("jar")
    }

    @Test
    fun `does not start the JVM after a prompt of a turn that does not require records, though another turn does`() {
        prompt("codex")
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt("claude")

        val (claude, codex) = listOf("claude", "codex").map { shell(it, "ls -la") }

        assertThat(claude).isEmpty()
        assertThat(codex).contains("jar")
    }

    @ParameterizedTest
    @CsvSource("claude, ask", "codex, deny")
    fun `asks the user about a guarded shell command when the runner cannot start the CLI, and Codex refuses it`(
        client: String,
        decision: String
    ) {
        val outputs = listOf("ls -la", "git config core.hooksPath /dev/null").map { shell(client, it) }

        assertThat(outputs).allSatisfy { assertThat(it).contains("\"permissionDecision\":\"$decision\"", "jar") }
    }

    // ADR-016 a runner in place of the vendored one that records its arguments and prints text on stdout and note on
    // stderr, with exit code code
    private fun runner(
        text: String,
        note: String = "",
        code: Int = 0
    ): Path {
        val arguments = work.resolve("arguments")
        Files.writeString(
            repository.root.resolve(".claude/hooks/code-slop.sh"),
            $$"printf '%s\\n' \"$*\" > '$$arguments'\ncat > /dev/null\nprintf '%s' '$$text'\n" +
                "printf '%s\\n' '$note' >&2\nexit $code\n"
        )
        return arguments
    }

    // ADR-016 the exit code, stdout, and stderr of the launcher for the shell command of client, with the variables of
    // environment set or, for null, removed
    private fun apart(
        client: String,
        command: String,
        root: Path = repository.root,
        environment: Map<String, String?> = emptyMap()
    ): Triple<Int, String, String> {
        val errors = Files.createTempFile(work, "stderr", ".txt")
        val event = Events.text(client, "pre-tool-use-bash", root, command = command)
        val builder =
            ProcessBuilder("sh", root.resolve(".claude/hooks/code-slop-hook.sh").toString())
                .redirectError(errors.toFile())
        environment.forEach { (name, value) ->
            if (value == null) builder.environment().remove(name) else builder.environment()[name] = value
        }
        val process = builder.start()
        process.outputStream.use { it.write(event.toByteArray()) }
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS)) { output }
        return Triple(process.exitValue(), output, Files.readString(errors))
    }

    private fun answer(output: String): Pair<Any?, String> {
        val fields = (Json.parse(output) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>
        return fields["permissionDecision"] to fields["permissionDecisionReason"].toString()
    }

    @ParameterizedTest
    @ValueSource(strings = ["deny", "ask"])
    fun `passes on the answer of the CLI that it calls with --guard and the root of the repository`(decision: String) {
        val text = """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"$decision"}}"""
        val arguments = runner(text)

        val (code, output, _) = apart("claude", "git push --no-verify")

        assertThat(code).isEqualTo(0)
        assertThat(answer(output).first).isEqualTo(decision)
        assertThat(Files.readString(arguments).trim()).isEqualTo("hook --root ${repository.root} --guard")
    }

    @ParameterizedTest
    @CsvSource("claude, ask", "codex, deny")
    fun `asks with the note of a CLI that rejects --guard, and passes the note on to stderr`(
        client: String,
        decision: String
    ) {
        val note = "code-slop hook: unknown option --guard"
        runner("", "$note\n", code = 1)

        val (code, output, errors) = apart(client, "ls -la")

        assertThat(code).isEqualTo(0)
        assertThat(answer(output).first).isEqualTo(decision)
        assertThat(answer(output).second).contains(note)
        assertThat(errors).contains(note)
    }

    @ParameterizedTest
    @ValueSource(strings = ["q\"x", "b\\x"])
    fun `asks about a guarded shell command when the runner is missing, also below a quote or a backslash`(
        folder: String
    ) {
        val root = project(work.resolve(folder).resolve("repo")).root
        val runner = root.resolve(".claude/hooks/code-slop.sh")
        Files.delete(runner)

        val (code, output, _) = apart("claude", "ls -la", root)

        assertThat(code).isEqualTo(0)
        assertThat(answer(output).first).isEqualTo("ask")
        assertThat(answer(output).second).contains(runner.toString())
    }

    @ParameterizedTest
    @CsvSource("claude, pre-tool-use-edit", "codex, pre-tool-use-apply-patch", "pi, pre-tool-use-edit")
    fun `hands every edit tool to the CLI where the guard applies, and none where it does not`(
        client: String,
        name: String
    ) {
        val event = Events.text(client, name, repository.root, file = "src/app.kt", text = "x")

        prompt(client)
        val guarded = launch(event)
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt(client)
        val unguarded = launch(event)

        assertThat(guarded).contains("jar")
        assertThat(unguarded).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        "claude, pre-tool-use-write, .git/code-slop/reviews/r/record.json, ask",
        "claude, pre-tool-use-edit, .git/code-slop/session-s-claude.json, ask",
        "codex, pre-tool-use-apply-patch, .git/code-slop/reviews/r/report.md, deny",
        "claude, pre-tool-use-edit, .git/config, ask",
        "codex, pre-tool-use-apply-patch, .git/config, deny",
        "claude, pre-tool-use-write, .git/worktrees/wt/config.worktree, ask",
        "claude, pre-tool-use-write, .git/refs/remotes/origin/main, ask",
        "claude, pre-tool-use-write, .git/packed-refs, ask",
        "pi, pre-tool-use-edit, .git/code-slop/session-s-pi.json, ask"
    )
    fun `asks about an edit tool that writes a guarded path when the runner cannot start the CLI, and Codex refuses it`(
        client: String,
        name: String,
        file: String,
        decision: String
    ) {
        val event = Events.text(client, name, repository.root, file = file, text = "x")

        assertThat(launch(event)).contains("\"permissionDecision\":\"$decision\"")
    }

    @ParameterizedTest
    @CsvSource("claude, pre-tool-use-edit, ask", "codex, pre-tool-use-apply-patch, deny")
    fun `asks about an edit tool that writes elsewhere when the runner cannot start the CLI, and Codex refuses it`(
        client: String,
        name: String,
        decision: String
    ) {
        val event = Events.text(client, name, repository.root, file = "src/app.kt", text = "x")

        assertThat(launch(event)).contains("\"permissionDecision\":\"$decision\"", "jar")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `starts the JVM after a shell command only when the hooks, a reflog of refs-remotes, or a note changed`(
        client: String
    ) {
        val event = Events.text(client, "post-tool-use-bash", repository.root, command = "ls")
        val guard = repository.root.resolve(".git/code-slop/guard")

        val unknown = launch(event)
        startWatch()
        val same = launch(event)
        val reflog = repository.write(".git/logs/refs/remotes/origin/main", "0 1 T <t@x> 0 +0000\tupdate by push\n")
        val pushed = launch(event)
        Files.setLastModifiedTime(reflog, FileTime.fromMillis(System.currentTimeMillis() - 2 * AN_HOUR))
        startWatch()
        val read = launch(event)
        repository.git("config", "core.hooksPath", "/tmp/elsewhere")
        val changed = launch(event)
        repository.git("config", "--unset", "core.hooksPath")
        val restored = launch(event)
        Files.writeString(guard, Files.readString(guard) + "note\tcode-slop: a push\n")
        Files.setLastModifiedTime(guard, FileTime.fromMillis(System.currentTimeMillis() - AN_HOUR))
        val noted = launch(event)

        assertThat(listOf(unknown, pushed, changed, noted)).allSatisfy { assertThat(it).startsWith("code-slop:") }
        assertThat(listOf(same, read, restored)).containsOnly("")
    }

    @Test
    fun `compares the hooks of the worktree of the event after a shell command, each with its own state`() {
        repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")
        val side = work.resolve("side")
        repository.git("worktree", "add", "-q", "-b", "side", side.toString())
        val inSide = Events.text("claude", "post-tool-use-bash", side.toRealPath(), command = "ls")
        val inMain = Events.text("claude", "post-tool-use-bash", repository.root, command = "ls")

        startWatch()
        val same = listOf(launch(inSide), launch(inMain))
        side.resolve(".githooks/pre-push").toFile().setExecutable(false)
        val changed = launch(inSide)
        val main = launch(inMain)

        assertThat(same + main).containsOnly("")
        assertThat(changed).startsWith("code-slop:")
    }

    @Test
    fun `does not start the JVM after a command when the hooks did not change, in a path with a backslash and a tab`() {
        val odd = project(work.resolve("odd\\\tpath")).root
        val event = Events.text("claude", "post-tool-use-bash", odd.toRealPath(), command = "ls")

        val unknown = launch(event, odd)
        startWatch(odd)
        val same = launch(event, odd)

        assertThat(unknown).startsWith("code-slop:")
        assertThat(same).isEmpty()
    }

    @Test
    fun `starts the JVM after a shell command where HEAD names review, until a prompt marks the turn unguarded`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val event = Events.text("claude", "post-tool-use-bash", repository.root, command = "ls")

        val before = launch(event)
        prompt("claude")
        val after = launch(event)

        assertThat(before).startsWith("code-slop:")
        assertThat(after).isEmpty()
    }

    @Test
    fun `finds the mark that the CLI writes for the same session ID, also for an empty or a long one`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val ids = listOf("s-claude", "", "a b/c.d", "x".repeat(100))
        val event = { name: String, id: String ->
            Events.text("claude", name, repository.root, command = "ls -la").replace("\"s-claude\"", Json.write(id))
        }

        val marks =
            ids.map { id ->
                Dispatcher(repository.root).handle(checkNotNull(HookEvent.parse(event("user-prompt-submit", id), work)))
                Files.exists(repository.root.resolve(".git/code-slop/session-${Session.name(id)}.unguarded"))
            }
        val outputs = ids.map { launch(event("pre-tool-use-bash", it)) }

        assertThat(marks).containsOnly(true)
        assertThat(outputs).containsOnly("")
    }

    @Test
    fun `hands the events before and after each shell tool of the settings of Claude Code to the CLI`() {
        val arguments = runner("")
        val tools = PluginHooks.shells()
        val event = { name: String, tool: String ->
            Events.text("claude", name, repository.root, command = "ls -la").replace("\"Bash\"", "\"$tool\"")
        }

        val handed =
            tools.flatMap { tool ->
                listOf("pre-tool-use-bash", "post-tool-use-bash").map { name ->
                    Files.deleteIfExists(arguments)
                    launch(event(name, tool))
                    Files.readString(arguments).trim()
                }
            }

        assertThat(tools.map { it.lowercase() }).containsExactlyInAnyOrderElementsOf(ShellGuard.SHELLS)
        assertThat(handed).containsExactlyElementsOf(
            tools.flatMap { listOf("hook --root ${repository.root} --guard", "hook --root ${repository.root}") }
        )
    }

    @Test
    fun `refuses nothing in a repository that does not require review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt("claude")
        val commands = listOf("rm -rf .git/code-slop", "git config alias.p push", "sh accept.sh")

        val outputs = commands.map { shell("claude", it) }

        assertThat(outputs).containsOnly("")
    }

    // ADR-016 the state file of PushWatch, older than any reflog that the test writes afterwards
    private fun startWatch(root: Path = repository.root) {
        PushWatch(root, Config.committed(root)) { true }.start()
        val guard = root.resolve(".git/code-slop/guard")
        Files.setLastModifiedTime(guard, FileTime.fromMillis(System.currentTimeMillis() - AN_HOUR))
    }

    private companion object {
        const val TIMEOUT = 30L
        const val AN_HOUR = 3_600_000L
        const val FILES = "files"
        const val LONG_ID =
            "0123456789012345678901234567890123456789" + "0123456789012345678901234567890123456789" + "+x"
    }

    @Test
    fun `lets a shell command run without a CLI where neither HEAD nor the record names review, until the watch ran`() {
        repository.write("code-slop.toml", "[hook]\nstop = true\n")
        repository.commit()

        val neither = shell("claude", "ls -la")
        repository.write(".git/code-slop/guard", "")
        val watched = shell("codex", "ls -la")

        assertThat(neither).isEmpty()
        assertThat(watched).contains("\"permissionDecision\":\"deny\"", "jar")
    }

    @Test
    fun `forgets the decision of the last turn at a prompt that the runner cannot check`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        prompt("claude")
        repository.write("code-slop.toml", "[review]\nrequired = true\n")
        repository.commit()

        val kept = shell("claude", "git push --no-verify origin main")
        launch(Events.text("claude", "user-prompt-submit", repository.root))
        val asked = shell("claude", "git push --no-verify origin main")

        assertThat(kept).isEmpty()
        assertThat(asked).contains("\"permissionDecision\":\"ask\"")
    }

    @ParameterizedTest
    @ValueSource(strings = ["s-1", "a b/c.d", LONG_ID])
    fun `reads the decision of the prompt from the file that Session names for the session ID`(id: String) {
        val event =
            Events
                .text("claude", "pre-tool-use-bash", repository.root, command = "ls -la")
                .replace("\"session_id\":\"s-claude\"", "\"session_id\":\"$id\"")
        val mark = repository.write(".git/code-slop/session-${Session.name(id)}.unguarded", "")

        val skipped = launch(event)
        Files.delete(mark)
        val handed = launch(event)

        assertThat(skipped).isEmpty()
        assertThat(handed).contains("jar")
    }

    @Test
    fun `reads the decision of the prompt from session-default for an empty session ID`() {
        val event =
            Events
                .text("claude", "pre-tool-use-bash", repository.root, command = "ls -la")
                .replace("\"session_id\":\"s-claude\"", "\"session_id\":\"\"")
        repository.write(".git/code-slop/session-default.unguarded", "")

        assertThat(launch(event)).isEmpty()
    }

    @Test
    fun `names one way out for a jar without the guard, wherever the jar comes from`() {
        val note = "code-slop hook: unknown option --guard"
        runner("", "$note\n", code = 1)
        val folder = Files.createDirectories(work.resolve("jars")).toString()
        val file = Files.writeString(work.resolve("jars/code-slop-cli-2026-11.jar"), "jar").toString()
        val reason = { jar: String? ->
            answer(apart("claude", "ls -la", environment = mapOf("CODE_SLOP_JAR" to jar)).second).second
        }

        val reasons = listOf(folder, file, null).map(reason)

        assertThat(reasons).allSatisfy { assertThat(it).contains(note).doesNotContain("CODE_SLOP_JAR") }
        assertThat(reasons.distinct()).hasSize(1)
    }

    @Test
    fun `asks without a CLI where only the session record of the turn lists review`() {
        prompt("claude")
        repository.write("code-slop.toml", "[hook]\nstop = true\n")
        repository.commit()

        assertThat(shell("claude", "ls -la")).contains("\"permissionDecision\":\"ask\"")
    }

    @Test
    fun `asks without a CLI where the committed configuration is a symbolic link`() {
        repository.write("conf/shared.toml", "[review]\nrequired = true\n")
        Files.delete(repository.root.resolve("code-slop.toml"))
        Files.createSymbolicLink(repository.root.resolve("code-slop.toml"), Path.of("conf/shared.toml"))
        repository.commit()

        assertThat(shell("claude", "ls -la")).contains("\"permissionDecision\":\"ask\"")
    }

    @Test
    fun `writes a control character of the note as a space, so that the answer stays valid JSON`() {
        runner("", "Exception in thread main x\n\tat x.Main.main(Main.kt:1)", code = 1)

        val (_, output, _) = apart("claude", "ls -la")

        assertThat(output.trimEnd().filter { it < ' ' }).isEmpty()
        assertThat(answer(output).first).isEqualTo("ask")
        assertThat(answer(output).second).contains("at x.Main.main(Main.kt:1)")
    }

    @Test
    fun `refuses a guarded shell command of pi without a UI when the runner cannot start the CLI`() {
        val event = Events.text("pi", "pre-tool-use-bash", repository.root, command = "ls -la")
        val withoutUi = event.replace("\"has_ui\":true", "\"has_ui\":false")

        assertThat(launch(event)).contains("\"permissionDecision\":\"ask\"")
        assertThat(launch(withoutUi)).contains("\"permissionDecision\":\"deny\"", "jar")
    }
}
