package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hook commands of this repository (ADR 017), run with jq on events. A stub in place of the wrapper script keeps
 * the arguments, the input, and the folder that a hook command passes, the command of code-slop runs in this JVM on
 * them, and the hook command then gets its exit code. A hook command must block a call that the command of code-slop
 * refuses with exit code 2, and let every other call run with exit code 0, also without jq.
 */
class ClientConfigurationsTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent
    private val calls by lazy { Files.createDirectories(work.resolve("calls")) }

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            commit()
            git("config", "core.hooksPath", ".githooks")
            write(
                STUB,
                $$"#!/bin/sh\nprintf '%s\\0' \"$@\" > \"$CALLS/args\"\npwd -P > \"$CALLS/dir\"\n" +
                    $$"cat > \"$CALLS/stdin\"\nexit \"$(cat \"$CALLS/code\")\"\n"
            )
        }
    }

    // ADR-017 the arguments, the stdin, and the working directory with which a hook command ran the stub
    private data class Call(
        val args: List<String>,
        val stdin: String,
        val dir: Path
    )

    // ADR-017 every hook command of the hook configuration [file]
    private fun lines(file: String): List<String> {
        val hooks = (Json.parse(Files.readString(checkout.resolve(file))) as Map<*, *>)["hooks"] as Map<*, *>
        return hooks.values.flatMap { entries ->
            (entries as List<*>).flatMap { entry ->
                ((entry as Map<*, *>)["hooks"] as List<*>).map { (it as Map<*, *>)["command"] as String }
            }
        }
    }

    // ADR-017 the hook command of [event] for a tool call of [tool] in the hook configuration [file]
    private fun line(
        file: String,
        tool: String,
        event: String = "PreToolUse"
    ): String {
        val hooks = (Json.parse(Files.readString(checkout.resolve(file))) as Map<*, *>)["hooks"] as Map<*, *>
        val entries = (hooks[event] as List<*>).map { it as Map<*, *> }
        val entry = entries.single { tool in "${it["matcher"]}".split('|') }
        return ((entry["hooks"] as List<*>).single() as Map<*, *>)["command"] as String
    }

    // ADR-017 the exit code of each hook command of [lines] for [event], run in the folder [dir]. A first run gives the
    // stub the exit code 0 and keeps the arguments, the input, and the folder that the hook command passes. The command
    // of code-slop runs on them in this JVM, or [command] stands for its exit code. When this exit code is not 0, the
    // hook command runs again, with the stub giving that exit code
    private fun exitCodes(
        lines: List<String>,
        event: Map<String, Any?>,
        command: Int? = null,
        dir: Path = repository.root
    ): List<Int> {
        val first = lines.map { line -> run(line, event, CheckResult.EXIT_CLEAN, dir).first to handed() }
        val codes = first.mapNotNull { it.second }.distinct().associateWith { command ?: command(it) }
        return lines.zip(first).map { [line, run] ->
            val code = run.second?.let(codes::getValue) ?: CheckResult.EXIT_CLEAN
            if (code == CheckResult.EXIT_CLEAN) run.first else run(line, event, code, dir).first
        }
    }

    private fun exitCode(
        line: String,
        event: Map<String, Any?>
    ): Int = exitCodes(listOf(line), event).single()

    // ADR-017 the call of the stub in the last run of a hook command, or null without a call
    private fun handed(): Call? =
        calls.resolve("args").takeIf(Files::exists)?.let { args ->
            val dir = Path.of(Files.readString(calls.resolve("dir")).trim())
            Call(Files.readString(args).split('\u0000').dropLast(1), Files.readString(calls.resolve("stdin")), dir)
        }

    private fun command(call: Call): Int {
        val input = ByteArrayInputStream(call.stdin.toByteArray())
        val ignored = PrintStream(ByteArrayOutputStream())
        return Cli(Terminal(ignored, ignored, call.dir, input)).run(call.args)
    }

    // ADR-017 the exit code and the output of the hook command [line] for [event] in the folder [dir], with the stub
    // giving [code], and with the folder [path] alone on the PATH where it is given
    private fun run(
        line: String,
        event: Map<String, Any?>,
        code: Int,
        dir: Path = repository.root,
        path: Path? = null
    ): Pair<Int, String> {
        Files.writeString(calls.resolve("code"), "$code")
        Files.deleteIfExists(calls.resolve("args"))
        val process = ProcessBuilder("sh", "-c", line).directory(dir.toFile()).redirectErrorStream(true)
        process.environment()["CLAUDE_PROJECT_DIR"] = repository.root.toString()
        process.environment()["CALLS"] = calls.toString()
        path?.let { process.environment()["PATH"] = it.toString() }
        val ended = process.finish(TIMEOUT, Json.write(event))
        return ended.code to ended.output
    }

    private fun event(
        tool: String,
        input: Map<String, Any?>
    ): Map<String, Any?> =
        mapOf(
            "hook_event_name" to "PreToolUse",
            "tool_name" to tool,
            "tool_input" to input,
            "cwd" to repository.root.toString()
        )

    private fun path(relative: String): String = repository.root.resolve(relative).toString()

    @Test
    fun `blocks each shell command that the guard refuses with exit code 2, and lets each other command run`() {
        val lines = listOf(line(CLAUDE, "Bash"), line(CODEX, "Bash"))
        val rows = RefusalsTest.rows()

        val codes = rows.map { exitCodes(lines, event("Bash", mapOf("command" to it.line))) }

        val expected = rows.map { row -> List(lines.size) { if (row.refused) BLOCKS else RUNS } }
        assertThat(rows.map { it.line }.zip(codes)).isEqualTo(rows.map { it.line }.zip(expected))
    }

    @Test
    fun `lets the call run when the command cannot run`() {
        val lines = listOf(line(CLAUDE, "Bash"), line(CODEX, "Bash"))
        val event = event("Bash", mapOf("command" to "git push --no-verify"))

        val codes = exitCodes(lines, event, command = CheckResult.EXIT_FAILURE)

        assertThat(codes).containsExactly(RUNS, RUNS)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Bash", "PowerShell", "Monitor"])
    fun `blocks a refused command of each tool of Claude Code that runs a shell command`(tool: String) {
        val line = line(CLAUDE, tool)

        val refused = exitCode(line, event(tool, mapOf("command" to "git push --no-verify")))
        val other = exitCode(line, event(tool, mapOf("command" to "git push")))

        assertThat(listOf(refused, other)).containsExactly(BLOCKS, RUNS)
    }

    @Test
    fun `blocks each tool call of Claude Code that writes a Git configuration file or the code-slop folder`() {
        val git = path(".git/config")
        val keep = mapOf("old_string" to "bare = false", "new_string" to "bare = false\n\tautocrlf = false")
        val edits =
            listOf(
                event("Write", mapOf("file_path" to git, "content" to "[user]\n\tname = A\n")) to BLOCKS,
                event("Edit", mapOf("file_path" to git) + keep) to BLOCKS,
                event("MultiEdit", mapOf("file_path" to path(".git/config.worktree"), "edits" to listOf(keep))) to
                    BLOCKS,
                event("Write", mapOf("file_path" to path(".git/worktrees/a\nb/config.worktree"), "content" to "x")) to
                    BLOCKS,
                event("Write", mapOf("file_path" to path("docs/notes.md"), "content" to "x")) to RUNS,
                event("Edit", mapOf("file_path" to "--root") + keep) to RUNS,
                event("NotebookEdit", mapOf("notebook_path" to path("docs/a.ipynb"), "new_source" to "x")) to RUNS,
                event("NotebookEdit", mapOf("notebook_path" to path(".git/code-slop/a.ipynb"), "new_source" to "x")) to
                    BLOCKS,
                event("Write", mapOf("content" to "x")) to RUNS
            )

        val codes = edits.map { [event, _] -> exitCode(line(CLAUDE, "${event["tool_name"]}"), event) }

        assertThat(codes).isEqualTo(edits.map { it.second })
    }

    @Test
    fun `blocks each patch of Codex that writes the code-slop folder or a Git configuration file`() {
        val line = line(CODEX, "apply_patch")
        val config = "*** Update File: .git/config\n@@\n-\tbare = false\n+\tbare = true"
        val patches =
            listOf(
                config to BLOCKS,
                "*** Add File: .git/code-slop/x\n+x" to BLOCKS,
                "*** Add File: docs/notes.md\n+x" to RUNS,
                "$config\n*** Add File: --json\n+x" to BLOCKS,
                "$config\n*** Add File: --x\n+x" to BLOCKS,
                "*** Add File: --root\n+x\n$config" to BLOCKS,
                "*** Add File: .git/code-slop/x\n+x\n*** Add File: --x\n+x" to BLOCKS
            )

        val codes =
            patches.map { [patch, _] ->
                exitCode(line, event("apply_patch", mapOf("command" to "*** Begin Patch\n$patch\n*** End Patch\n")))
            }

        assertThat(codes).isEqualTo(patches.map { it.second })
    }

    @Test
    fun `checks a file after an edit or a patch also when its path starts with two hyphens`() {
        val test = "--SleepyTest.kt"
        repository.write(test, SLEEPY)
        val patch = "*** Begin Patch\n*** Add File: $test\n+x\n*** End Patch\n"
        val after = { input: Map<String, Any?> ->
            mapOf("session_id" to "s", "tool_input" to input, "cwd" to repository.root.toString())
        }

        val patched = exitCode(line(CODEX, "apply_patch", "PostToolUse"), after(mapOf("command" to patch)))
        val edited =
            listOf("Edit", "Write", "MultiEdit").map { tool ->
                exitCode(line(CLAUDE, tool, "PostToolUse"), after(mapOf("file_path" to test)))
            }

        assertThat(patched).isEqualTo(BLOCKS)
        assertThat(edited).containsExactly(BLOCKS, BLOCKS, BLOCKS)
    }

    @Test
    fun `blocks a refused command of the project also when the agentic coding tool runs the hook in another folder`() {
        val elsewhere = Files.createDirectories(work.resolve("elsewhere"))
        val lines = listOf(line(CLAUDE, "Bash"), line(CODEX, "Bash"))

        val codes = exitCodes(lines, event("Bash", mapOf("command" to "git push --no-verify")), dir = elsewhere)

        assertThat(codes).containsExactly(BLOCKS, BLOCKS)
    }

    @Test
    fun `each hook command of Codex runs its command in the folder of the hook for an event without cwd`() {
        val patch = "*** Begin Patch\n*** Add File: notes.md\n+git push --no-verify\n*** End Patch\n"
        val event = mapOf("session_id" to "s", "tool_input" to mapOf("command" to patch))
        val lines = lines(CODEX)

        val calls = lines.map { line -> run(line, event, CheckResult.EXIT_CLEAN).first to handed() }

        assertThat(lines).hasSize(CODEX_LINES)
        assertThat(calls).allSatisfy { [code, call] ->
            val args = checkNotNull(call).args
            assertThat(code).isEqualTo(RUNS)
            assertThat(call.dir).isEqualTo(repository.root.toRealPath())
            assertThat(Path.of(args[args.indexOf("--root") + 1]).toRealPath()).isEqualTo(repository.root.toRealPath())
        }
    }

    @Test
    fun `lets each call run with a note that names jq when jq is missing`() {
        val bin = Files.createDirectories(work.resolve("bin"))
        listOf("sh", "git", "cat").forEach { name ->
            val tool = listOf("/usr/bin", "/bin").map { Path.of(it, name) }.first(Files::isExecutable)
            Files.createSymbolicLink(bin.resolve(name), tool)
        }
        val lines = listOf(CLAUDE, CODEX).flatMap(::lines).filter { "jq " in it }
        val event = event("Bash", mapOf("command" to "git push --no-verify")) + ("session_id" to "s")

        val runs = lines.map { line -> run(line, event, CheckResult.EXIT_ISSUES, path = bin) to handed() }

        assertThat(lines).hasSize(JQ_LINES)
        assertThat(runs).allSatisfy { [run, call] ->
            assertThat(run.first).isEqualTo(RUNS)
            assertThat(run.second).startsWith("code-slop:").contains("jq")
            assertThat(call).isNull()
        }
    }

    private companion object {
        const val CLAUDE = ".claude/settings.json"
        const val CODEX = ".codex/hooks.json"
        const val STUB = "plugins/code-slop/hooks/run-code-slop.sh"
        const val BLOCKS = 2
        const val RUNS = 0
        const val TIMEOUT = 30L
        const val JQ_LINES = 8
        const val CODEX_LINES = 4
        const val SLEEPY =
            "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
                "        Thread.sleep(10)\n    }\n}\n"
    }
}
