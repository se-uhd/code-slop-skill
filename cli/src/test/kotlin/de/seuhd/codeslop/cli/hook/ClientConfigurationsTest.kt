package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Ended
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hook commands of this repository (ADR 017), run with jq on events. A stub in place of the wrapper script keeps
 * the arguments, the input, and the folder that a hook command passes, the command of code-slop runs in this JVM on
 * them, and the hook command then gets its exit code and its rows. A hook command must block a call that the command
 * of code-slop refuses with exit code 2, and let every other call run with exit code 0, also without jq. At the end of
 * a turn, it must show the user each other output.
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
            write(WRAPPER, STUB)
        }
    }

    // ADR-017 how a command of code-slop ends: its exit code and its rows on stderr
    private data class Answer(
        val code: Int,
        val rows: String = ""
    )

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

    // ADR-017 the hook command of [event] in the hook configuration [file], for a tool call of [tool] or without a tool
    private fun line(
        file: String,
        tool: String?,
        event: String = "PreToolUse"
    ): String {
        val hooks = (Json.parse(Files.readString(checkout.resolve(file))) as Map<*, *>)["hooks"] as Map<*, *>
        val entries = (hooks[event] as List<*>).map { it as Map<*, *> }
        val entry = entries.single { tool == null || tool in "${it["matcher"]}".split('|') }
        return ((entry["hooks"] as List<*>).single() as Map<*, *>)["command"] as String
    }

    // ADR-017 the end of each hook command of [lines] for [event], run in the folder [dir]. A first run gives the stub
    // the exit code 0 and keeps what the hook command passes. The command of code-slop runs on it in this JVM, or
    // [answer] stands for its end. When it gives a row or another exit code, the hook command runs again with them
    private fun runs(
        lines: List<String>,
        event: Map<String, Any?>,
        answer: Answer? = null,
        dir: Path = repository.root
    ): List<Ended> {
        val first = lines.map { line -> run(line, event, CLEAN, dir) to handed() }
        val answers = first.mapNotNull { it.second }.distinct().associateWith { answer ?: command(it) }
        return lines.zip(first).map { [line, run] ->
            val given = run.second?.let(answers::getValue) ?: CLEAN
            if (given == CLEAN) run.first else run(line, event, given, dir)
        }
    }

    private fun exitCodes(
        lines: List<String>,
        event: Map<String, Any?>,
        answer: Answer? = null,
        dir: Path = repository.root
    ): List<Int> = runs(lines, event, answer, dir).map { it.code }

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

    private fun command(call: Call): Answer {
        val input = ByteArrayInputStream(call.stdin.toByteArray())
        val ignored = PrintStream(ByteArrayOutputStream())
        val err = ByteArrayOutputStream()
        val code = Cli(Terminal(ignored, PrintStream(err), call.dir, input)).run(call.args)
        return Answer(code, err.toString())
    }

    // ADR-017 the wrapper script and the folder of the jar in the repository that the last run of a hook command took
    private fun programs(
        line: String,
        event: Map<String, Any?>
    ): List<Path> {
        run(line, event, CLEAN)
        return programs()
    }

    private fun programs(): List<Path> {
        val root = repository.root
        return Files.readAllLines(calls.resolve("programs")).distinct().map(Path::of).map {
            if (it.startsWith(root)) root.toRealPath().resolve(root.relativize(it)) else it
        }
    }

    private fun ownPrograms(): List<Path> =
        listOf(WRAPPER, "cli/build/libs").map { repository.root.toRealPath().resolve(it) }

    // ADR-017 the path after each `--root` in the calls of the stub in the last run of a hook command
    private fun roots(): List<String> =
        Files.readAllLines(calls.resolve("all")).flatMap {
            it.substringAfter("--root ").substringBefore(" --session").split(" --root ")
        }

    // ADR-017 the end of the hook command [line] for [event] in the folder [dir] of the [project], with the stub giving
    // [answer], with the folder [path] alone on the PATH and with the [envFile] of Claude Code where they are given
    private fun run(
        line: String,
        event: Map<String, Any?>,
        answer: Answer,
        dir: Path = repository.root,
        path: Path? = null,
        project: Path = repository.root,
        envFile: Path? = null
    ): Ended {
        Files.writeString(calls.resolve("code"), "${answer.code}")
        for (file in listOf("all", "programs")) Files.writeString(calls.resolve(file), "")
        Files.writeString(calls.resolve("rows"), answer.rows)
        Files.deleteIfExists(calls.resolve("args"))
        val process = ProcessBuilder("sh", "-c", line).directory(dir.toFile())
        process.environment()["CLAUDE_PROJECT_DIR"] = project.toString()
        process.environment()["CALLS"] = calls.toString()
        path?.let { process.environment()["PATH"] = it.toString() }
        process.environment().remove("CLAUDE_ENV_FILE")
        envFile?.let { process.environment()["CLAUDE_ENV_FILE"] = it.toString() }
        return process.finish(TIMEOUT, Json.write(event))
    }

    // ADR-017 the rows that a hook command at the end of a turn shows the user, from its JSON object on stdout
    private fun shown(ended: Ended): String {
        val answer = Json.parse(ended.output) as Map<*, *>
        assertThat(answer.keys).containsExactly("systemMessage")
        return answer["systemMessage"] as String
    }

    // ADR-017 a linked worktree with the stub, without another change
    private fun linked(): Path {
        val linked = work.toRealPath().resolve("linked")
        repository.git("worktree", "add", "-q", "--detach", linked.toString())
        Files.createDirectories(linked.resolve(WRAPPER).parent)
        Files.writeString(linked.resolve(WRAPPER), STUB)
        return linked
    }

    private fun stops(): List<String> = listOf(CLAUDE, CODEX).map { line(it, null, "Stop") }

    private fun starts(): List<String> = listOf(CLAUDE, CODEX).map { line(it, null, "SessionStart") }

    private fun turn(
        cwd: Path = repository.root,
        source: String? = null
    ): Map<String, Any?> = mapOf("session_id" to "s", "cwd" to cwd.toString(), "source" to source)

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

        val codes = exitCodes(lines, event, Answer(CheckResult.EXIT_FAILURE))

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
        val event = mapOf("session_id" to "s", "source" to "startup", "tool_input" to mapOf("command" to patch))
        val lines = lines(CODEX)

        val calls = lines.map { line -> run(line, event, CLEAN) to handed() }

        assertThat(lines).hasSize(CODEX_LINES)
        assertThat(lines.map { programs(it, event) }).containsOnly(ownPrograms())
        assertThat(calls).allSatisfy { [ended, call] ->
            val args = checkNotNull(call).args
            assertThat(ended.code).isEqualTo(RUNS)
            assertThat(call.dir).isEqualTo(repository.root.toRealPath())
            assertThat(Path.of(args[args.indexOf("--root") + 1]).toRealPath()).isEqualTo(repository.root.toRealPath())
        }
    }

    @Test
    fun `each hook command of Claude Code runs the wrapper script and the jar of the project`() {
        val input = mapOf("command" to "git push --no-verify", "file_path" to path("a.md"))
        val event = event("Edit", input) + ("session_id" to "s") + ("source" to "startup")

        val runs = lines(CLAUDE).map { programs(it, event) }

        assertThat(runs).hasSize(CLAUDE_LINES).containsOnly(ownPrograms())
    }

    @Test
    fun `lets each call run with a note that names jq when jq is missing`() {
        val bin = Files.createDirectories(work.resolve("bin"))
        listOf("sh", "git", "cat").forEach { name ->
            val tool = listOf("/usr/bin", "/bin").map { Path.of(it, name) }.first(Files::isExecutable)
            Files.createSymbolicLink(bin.resolve(name), tool)
        }
        val stops = stops()
        val lines = listOf(CLAUDE, CODEX).flatMap(::lines).filter { "jq " in it && it !in stops }
        val event = event("Bash", mapOf("command" to "git push --no-verify")) + turn(source = "startup")
        val refusal = Answer(CheckResult.EXIT_ISSUES)

        val runs = lines.map { line -> run(line, event, refusal, path = bin) to handed() }
        val ends = stops.map { line -> run(line, event, refusal, path = bin) to handed() }

        assertThat(lines).hasSize(JQ_LINES)
        assertThat(runs).allSatisfy { [run, call] ->
            assertThat(run.code to run.output).isEqualTo(RUNS to "")
            assertThat(run.error).startsWith("code-slop:").contains("jq")
            assertThat(call).isNull()
        }
        assertThat(ends).allSatisfy { [run, call] ->
            assertThat(run.code to run.error).isEqualTo(RUNS to "")
            assertThat(shown(run)).startsWith("code-slop:").contains("jq")
            assertThat(call).isNull()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = [CLAUDE, CODEX])
    fun `the end of a turn shows a finding from before the start to the user, and blocks after a change of the file`(
        client: String
    ) {
        repository.write(TEST, SLEEPY)
        val end = { runs(listOf(line(client, null, "Stop")), turn()).single() }

        val started = runs(listOf(line(client, null, "SessionStart")), turn(source = "startup")).single()
        val before = end()
        repository.write(TEST, "$SLEEPY\n")
        val after = end()

        assertThat(listOf(started.code, started.output, started.error)).containsExactly(RUNS, "", "")
        assertThat(before.code to before.error).isEqualTo(RUNS to "")
        assertThat(OutputRows.placesAndKinds(shown(before)))
            .containsExactly("code-slop" to "issues-outside-the-session", "$TEST:6" to "fixed-wait")
        assertThat(after.code to after.output).isEqualTo(BLOCKS to "")
        assertThat(OutputRows.placesAndKinds(after.error))
            .startsWith("code-slop" to "blocking-issues", "$TEST:6" to "fixed-wait")
    }

    @Test
    fun `the end of a turn shows a note without a finding to the user, and prints nothing without a row`() {
        val silent = runs(stops(), turn())
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.git("config", "core.hooksPath", "elsewhere")

        val noted = runs(stops(), turn())

        assertThat(silent).hasSize(2).allSatisfy {
            assertThat(listOf(it.code, it.output, it.error)).containsExactly(RUNS, "", "")
        }
        assertThat(noted).hasSize(2).allSatisfy {
            assertThat(it.code to it.error).isEqualTo(RUNS to "")
            assertThat(OutputRows.placesAndKinds(shown(it))).containsExactly(null to "disabled-git-hooks")
        }
    }

    @Test
    fun `the end of a turn shows the note of the wrapper script to the user when the jar is missing`() {
        repository.write(WRAPPER, Files.readString(checkout.resolve(WRAPPER)))

        val ends = stops().map { line -> run(line, turn(), CLEAN) }
        val started = starts().map { line -> run(line, turn(source = "startup"), CLEAN) }

        assertThat(ends).hasSize(2).allSatisfy {
            assertThat(it.code to it.error).isEqualTo(RUNS to "")
            assertThat(shown(it)).startsWith("code-slop:").contains("CODE_SLOP_JAR")
        }
        assertThat(started).hasSize(2).allSatisfy {
            assertThat(it.code to it.output).isEqualTo(RUNS to "")
            assertThat(it.error).startsWith("code-slop:").contains("CODE_SLOP_JAR")
        }
    }

    @Test
    fun `the end of a turn checks the linked worktree that the event names as cwd`() {
        val linked = linked()
        val folder = Files.createDirectories(linked.resolve(TEST).parent)
        Files.writeString(linked.resolve(TEST), SLEEPY)

        val main = runs(stops(), turn())
        val entered =
            stops().flatMapIndexed { index, line -> runs(listOf(line), turn(folder) + ("session_id" to "s-$index")) }

        assertThat(main.map { it.code }).containsExactly(RUNS, RUNS)
        assertThat(entered.map { it.code }).containsExactly(BLOCKS, BLOCKS)
        assertThat(entered.map { OutputRows.placesAndKinds(it.error).drop(1).first() })
            .containsOnly("$TEST:6" to "fixed-wait")
    }

    @Test
    fun `the start and the end of a turn take the linked worktree of cwd, and in Claude Code also the project`() {
        val linked = linked()
        val project = repository.root.toRealPath().toString()

        val runs =
            (starts() + stops()).map { line ->
                run(line, turn(linked, "clear"), CLEAN)
                roots() to programs()
            }

        assertThat(listOf(runs[0], runs[2]).map { it.second }).containsOnly(ownPrograms())
        assertThat(runs.map { it.first }).containsExactly(
            listOf(project, "$linked"),
            listOf("$linked"),
            listOf(project, "$linked"),
            listOf("$linked")
        )
    }

    @Test
    fun `the end of a turn of Claude Code stops blocking when no finding is gone in the project and in the worktree`() {
        val linked = linked()
        val two = SLEEPY.replace("Thread.sleep(10)", "Thread.sleep(10)\n        Thread.sleep(20)")
        repository.write(TEST, two)
        Files.createDirectories(linked.resolve(TEST).parent)
        Files.writeString(linked.resolve(TEST), two)
        val end = { runs(listOf(line(CLAUDE, null, "Stop")), turn(linked)).single() }

        val first = end()
        repository.write(TEST, SLEEPY)
        val later = List(2) { end() }

        val headings = first.error.lines().filter { "[blocking-issues]" in it }
        assertThat(headings.map { "$linked" in it }).containsExactly(false, true)
        assertThat(headings.first()).contains(repository.root.toRealPath().toString())
        assertThat((listOf(first) + later).map { it.code }).containsExactly(BLOCKS, BLOCKS, RUNS)
    }

    @Test
    fun `the start and the end of a turn of Claude Code take the project when cwd is outside its worktrees`() {
        val folders =
            listOf(Files.createDirectories(work.resolve("outside")), Repository(work.resolve("foreign")).root)
        val lines = listOf("SessionStart", "Stop").map { line(CLAUDE, null, it) }

        val roots =
            lines.flatMap { line ->
                folders.map { folder ->
                    run(line, turn(folder, "startup"), CLEAN)
                    roots()
                }
            }

        assertThat(roots).hasSize(4).containsOnly(listOf(repository.root.toRealPath().toString()))
    }

    @Test
    fun `the start and the end of a turn of Claude Code take a project once that a link names or Git does not know`() {
        val link = Files.createSymbolicLink(work.resolve("link"), repository.root)
        val plain = Files.createDirectories(work.resolve("plain")).toRealPath()
        Files.createDirectories(plain.resolve(WRAPPER).parent)
        Files.writeString(plain.resolve(WRAPPER), STUB)
        val lines = listOf("SessionStart", "Stop").map { line(CLAUDE, null, it) }

        val roots =
            lines.flatMap { line ->
                listOf(link, plain).map { project ->
                    run(line, turn(project, "startup"), CLEAN, project = project)
                    roots()
                }
            }

        val taken = listOf(listOf(repository.root.toRealPath().toString()), listOf(plain.toString()))
        assertThat(roots).isEqualTo(taken + taken)
    }

    @Test
    fun `the end of a turn of Codex shows a message to the user when cwd is outside a repository`() {
        val outside = Files.createDirectories(work.resolve("outside"))

        val ended = run(line(CODEX, null, "Stop"), turn(outside), CLEAN)

        assertThat(ended.code to ended.error).isEqualTo(RUNS to "")
        assertThat(shown(ended)).contains("code-slop:", "Git")
        assertThat(handed()).isNull()
    }

    @Test
    fun `the start of a session of Claude Code sets the folder of the jar for commands in each folder`() {
        val file = work.resolve("environment of the session")

        run(line(CLAUDE, null, "SessionStart"), turn(source = "startup"), CLEAN, envFile = file)

        val command = $$"unset CODE_SLOP_JAR; . \"$0\" && printenv CODE_SLOP_JAR"
        val read = ProcessBuilder("sh", "-c", command, file.toString()).finish(TIMEOUT)
        assertThat(read.output.trim()).isEqualTo("${repository.root.resolve("cli/build/libs")}")
    }

    @ParameterizedTest
    @CsvSource("startup, true", "clear, true", "resume, false", "compact, false", "fork, false")
    fun `records the changed files only at an event that starts a session without earlier work of the agent`(
        source: String,
        records: Boolean
    ) {
        val calls = starts().map { line -> run(line, turn(source = source), CLEAN) to handed() }

        assertThat(calls).hasSize(2).allSatisfy { [ended, call] ->
            assertThat(listOf(ended.code, ended.output, ended.error)).containsExactly(RUNS, "", "")
            assertThat(call?.args?.first()).isEqualTo("record-changed-files".takeIf { records })
        }
    }

    private companion object {
        const val CLAUDE = ".claude/settings.json"
        const val CODEX = ".codex/hooks.json"
        const val WRAPPER = "plugins/code-slop/hooks/run-code-slop.sh"
        const val STUB =
            $$"#!/bin/sh\nprintf '%s\\0' \"$@\" > \"$CALLS/args\"\npwd -P > \"$CALLS/dir\"\n" +
                $$"cat > \"$CALLS/stdin\"\ncat \"$CALLS/rows\" >&2\necho \"$*\" >> \"$CALLS/all\"\n" +
                $$"printf '%s\\n' \"$0\" \"$CODE_SLOP_JAR\" >> \"$CALLS/programs\"\n" +
                $$"exit \"$(cat \"$CALLS/code\")\"\n"
        const val TEST = "src/test/kotlin/SleepyTest.kt"
        val CLEAN = Answer(CheckResult.EXIT_CLEAN)
        const val BLOCKS = 2
        const val RUNS = 0
        const val TIMEOUT = 30L
        const val JQ_LINES = 8
        const val CLAUDE_LINES = 5
        const val CODEX_LINES = 5
        const val SLEEPY =
            "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
                "        Thread.sleep(10)\n    }\n}\n"
    }
}
