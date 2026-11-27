package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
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
import java.time.Duration
import java.time.Instant

class DispatcherTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val dispatcher by lazy { Dispatcher(repository.root) }

    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"
    private val clean = "class CleanTest {\n    fun x() {\n        check(1 + 1 == 2)\n    }\n}\n"

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `returns the findings of an edited test file with exit code 2`(client: String) {
        repository.write(sleepyTest, sleepy)

        val output = dispatcher.handle(Events.edit(client, repository.root, sleepyTest))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$sleepyTest:6: [I5]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `stays silent after an edit of a clean test file`(client: String) {
        repository.write("src/test/kotlin/CleanTest.kt", clean)

        val output = dispatcher.handle(Events.edit(client, repository.root, "src/test/kotlin/CleanTest.kt"))

        assertThat(output).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `scans the test files of a new commit`(client: String) {
        repository.write(sleepyTest, sleepy)
        repository.commit()

        val output =
            dispatcher.handle(
                Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit -m x")
            )

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("[I5]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["src/test/kotlin/ÄpfelTest.kt", "src/test/kotlin/Quote\"Test.kt"])
    fun `scans the test files of a new commit with a name that Git quotes`(path: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(path, sleepy)
        repository.commit()

        val output =
            dispatcher.handle(Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$path:6: [I5]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `ignores a command that names git commit when HEAD did not move in the turn`(client: String) {
        repository.write(sleepyTest, sleepy)
        repository.commit("test: add the test of the user\n\n- Add it")
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
        val commands = listOf("grep -rn \"git commit\" docs", "git log --grep=\"git commit\"", "git commit -m x")

        val outputs =
            commands.map {
                dispatcher.handle(Events.parse(client, "post-tool-use-bash", repository.root, command = it))
            }

        assertThat(outputs).containsOnly(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks a commit of the turn once`(client: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
        repository.write(sleepyTest, sleepy)
        repository.commit()

        val first =
            dispatcher.handle(
                Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit")
            )
        val again =
            dispatcher.handle(
                Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit")
            )

        assertThat(first.stderr).contains("$sleepyTest:6: [I5]")
        assertThat(again).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @Test
    fun `checks a commit of the powershell tool of pi`() {
        repository.write(sleepyTest, sleepy)
        repository.commit()
        val event =
            Events
                .parse(
                    "pi",
                    "post-tool-use-bash",
                    repository.root,
                    command = "git commit"
                ).copy(tool = "powershell")

        assertThat(dispatcher.handle(event).stderr).contains("$sleepyTest:6: [I5]")
    }

    @Test
    fun `answers a failed shell command with the name of its event`() {
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
        val event =
            Events.parse(
                "claude",
                "post-tool-use-failure-bash",
                repository.root,
                command = "git commit && git push"
            )

        val output = dispatcher.handle(event)
        val specific = (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>

        assertThat(specific["hookEventName"]).isEqualTo("PostToolUseFailure")
        assertThat(specific["additionalContext"].toString()).contains("core.hooksPath")
    }

    @Test
    fun `deletes the records of sessions that ended a month ago at the start of a turn`() {
        val state = Files.createDirectories(repository.root.resolve(".git/code-slop"))
        val old = listOf("session-old.json", "stop-old").map { Files.writeString(state.resolve(it), "{}") }
        old.forEach { Files.setLastModifiedTime(it, FileTime.from(Instant.now().minus(Duration.ofDays(DAYS)))) }
        val recent = Files.writeString(state.resolve("session-recent.json"), "{}")

        dispatcher.handle(Events.parse("claude", "user-prompt-submit", repository.root))

        assertThat(old).allMatch { Files.notExists(it) }
        assertThat(recent).exists()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `prints nothing at the start of a turn`(client: String) {
        repository.write(sleepyTest, sleepy)

        assertThat(
            dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
        ).isEqualTo(HookOutput(0))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn once and then lets it end when nothing changed`(client: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit(client, repository.root, sleepyTest))

        val first = dispatcher.handle(Events.parse(client, "stop", repository.root, active = false))
        val second = dispatcher.handle(Events.parse(client, "stop", repository.root, active = true))

        assertThat(decision(first)).isEqualTo("block")
        assertThat((Json.parse(second.stdout) as Map<*, *>).keys).containsExactly("systemMessage")
        assertThat(listOf(first.exitCode, second.exitCode)).containsOnly(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `reports the findings of a turn without a block when stop-blocks is 0`() {
        repository.write("code-slop.toml", "[hook]\nstop-blocks = 0\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))

        val output = Json.parse(dispatcher.handle(Events.parse("claude", "stop", repository.root)).stdout) as Map<*, *>

        assertThat(output.keys).containsExactly("systemMessage")
    }

    @ParameterizedTest
    @ValueSource(strings = ["[hook]\nstop = false\n", "[hook]\nstop-blocks = 0\n", "[hook\n"])
    fun `blocks the end of a turn whatever the agent wrote into the configuration without a commit`(config: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
        repository.write("code-slop.toml", config)

        val output = dispatcher.handle(Events.parse("claude", "stop", repository.root))

        assertThat(decision(output)).isEqualTo("block")
        assertThat(output.stdout).contains("code-slop.toml")
    }

    @Test
    fun `lets a turn end without output when the touched tests are clean`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write("src/test/kotlin/CleanTest.kt", clean)
        dispatcher.handle(Events.edit("claude", repository.root, "src/test/kotlin/CleanTest.kt"))

        assertThat(dispatcher.handle(Events.parse("claude", "stop", repository.root))).isEqualTo(HookOutput(0))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a turn end that touched no test, whatever the working tree holds`(client: String) {
        repository.write("src/test/kotlin/OldTest.kt", sleepy)
        repository.commit()
        repository.write("src/test/kotlin/OldTest.kt", sleepy + "// half-written by the user\n")
        repository.write(sleepyTest, sleepy)

        assertThat(dispatcher.handle(Events.parse(client, "stop", repository.root))).isEqualTo(HookOutput(0))
    }

    @Test
    fun `lets a turn end that another session touched the tests of`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest).copy(sessionId = "other"))

        assertThat(dispatcher.handle(Events.parse("claude", "stop", repository.root))).isEqualTo(HookOutput(0))
    }

    @Test
    fun `forgets the touched tests when the turn ends`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
        dispatcher.handle(Events.parse("claude", "stop", repository.root, active = false))
        dispatcher.handle(Events.parse("claude", "stop", repository.root, active = true))

        assertThat(dispatcher.handle(Events.parse("claude", "stop", repository.root))).isEqualTo(HookOutput(0))
    }

    @ParameterizedTest
    @ValueSource(strings = ["outside", "nested"])
    fun `blocks the end of a turn when the agent ended it outside the project`(where: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
        val cwd =
            if (where == "nested") {
                Repository(repository.root.resolve("vendor-lib")).root
            } else {
                Files.createDirectories(work.resolve("outside"))
            }

        assertThat(decision(dispatcher.handle(Events.parse("claude", "stop", cwd)))).isEqualTo("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn after the agent committed the test that it touched`(client: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit(client, repository.root, sleepyTest))
        repository.commit()

        assertThat(decision(dispatcher.handle(Events.parse(client, "stop", repository.root)))).isEqualTo("block")
    }

    @Test
    fun `blocks the end of a turn on a staged test in a repository without commits`() {
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
        repository.git("add", "-A")

        assertThat(decision(dispatcher.handle(Events.parse("claude", "stop", repository.root)))).isEqualTo("block")
    }

    private fun decision(output: HookOutput): Any? =
        (runCatching { Json.parse(output.stdout) }.getOrNull() as? Map<*, *>)?.get("decision")

    @Test
    fun `ignores an edit in another repository`() {
        val other = Repository(work.resolve("other"))
        other.write(sleepyTest, sleepy)

        assertThat(dispatcher.handle(Events.edit("claude", other.root, sleepyTest))).isEqualTo(HookOutput(0))
    }

    @Test
    fun `ignores a shell command without a commit`() {
        val output =
            dispatcher.handle(
                Events.parse("claude", "post-tool-use-bash", repository.root, command = "ls -la")
            )

        assertThat(output).isEqualTo(HookOutput(0))
    }

    @Test
    fun `turns a check off through the configuration`() {
        repository.write("code-slop.toml", "[hook]\ntests = false\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)

        assertThat(dispatcher.handle(Events.edit("claude", repository.root, sleepyTest)).exitCode).isEqualTo(0)
    }

    @Test
    fun `checks the comments of an edited file only in a language that the configuration names`() {
        val script = "scripts/a.sh"
        repository.write(script, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")

        val unnamed = dispatcher.handle(Events.edit("claude", repository.root, script))
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"shell\"]\n")
        repository.commit()
        val named = dispatcher.handle(Events.edit("claude", repository.root, script))

        assertThat(unnamed).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(named.stderr).contains("$script:3:").contains("(CM1)")
    }

    @Test
    fun `writes the rule lists with the markers of the configuration after an edit of a rule file`() {
        val marker = "<!-- Generated by textcheck rules. -->"
        repository.write(
            "code-slop.toml",
            "[markdown]\nlimits = \"limits.yml\"\n" +
                "[markdown.rule-index]\nbegin = \"$marker\"\ntargets = [\"CLAUDE.md\"]\n"
        )
        repository.write("limits.yml", "lineLength: 120\nfiles:\n  - glob: \"**\"\n    source: \"test\"\n")
        repository.write("CLAUDE.md", "# CLAUDE.md\n\n$marker\nold\n<!-- End of the generated list. -->\n")
        repository.write(".claude/rules/a.md", "---\ndescription: \"the rule a.\"\npaths:\n  - \"a/**\"\n---\n")
        repository.commit()

        val output = dispatcher.handle(Events.edit("claude", repository.root, ".claude/rules/a.md"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(repository.root.resolve("CLAUDE.md")).content().contains("$marker\n- `a.md`: the rule a.\n")
    }

    @Test
    fun `names the Git hooks that the clone has not enabled after a commit`() {
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()

        val output =
            dispatcher.handle(
                Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit")
            )
        val note = (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(note["additionalContext"].toString()).contains("core.hooksPath .githooks")
    }

    @Test
    fun `stays silent after a commit when the clone has enabled the Git hooks`() {
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")

        assertThat(
            dispatcher.handle(Events.parse("codex", "post-tool-use-bash", repository.root, command = "git commit"))
        ).isEqualTo(HookOutput(0))
    }

    @Test
    fun `reports the violations of the message of a new commit`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write("a.txt", "a\n")
        repository.commit("Add a feature")
        val event = Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit -m x")

        val output = dispatcher.handle(event)

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).startsWith("commit ${repository.git("rev-parse", "HEAD").take(7)}:")
    }

    @Test
    fun `turns the check of the commit message off through the configuration`() {
        repository.write("code-slop.toml", "[hook]\ncommit = false\n")
        repository.commit()
        repository.write("a.txt", "a\n")
        repository.commit("Add a feature")
        val event = Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit -m x")

        assertThat(dispatcher.handle(event)).isEqualTo(HookOutput(0))
    }

    @Test
    fun `ignores a commit command in a repository without commits`() {
        repository.write(sleepyTest, sleepy)
        val event = Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit -m x")

        assertThat(dispatcher.handle(event)).isEqualTo(HookOutput(0))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `returns the violations of an edited Markdown file`(client: String) {
        repository.write(
            "config/markdown/limits.yml",
            "lineLength: 20\nfiles:\n  - path: README.md\n    maxLines: 9\n    source: \"test\"\n"
        )
        repository.write("README.md", "a line that is longer than the limit\n")

        val output = dispatcher.handle(Events.edit(client, repository.root, "README.md"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).startsWith("README.md:1:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `returns the violations of the comments of an edited code file`(client: String) {
        repository.write("src/price.ts", "export const total = 1; // A plain comment.\n")

        val output = dispatcher.handle(Events.edit(client, repository.root, "src/price.ts"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).startsWith("src/price.ts:1:")
    }

    @Test
    fun `reports a check that throws as a failure with exit code 1`() {
        val failing =
            object : Check {
                override val name = "scan-tests"

                override fun check(request: CheckRequest): CheckResult = error("the scanner broke")
            }
        repository.write(sleepyTest, sleepy)

        val output = Dispatcher(repository.root, failing).handle(Events.edit("claude", repository.root, sleepyTest))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(output.stderr).startsWith("scan-tests")
    }

    @Test
    fun `tells the user at the end of a turn when the scan of the changed tests fails`() {
        val failing =
            object : Check {
                override val name = "scan-tests"

                override fun check(request: CheckRequest) = CheckResult(failures = listOf("cannot read a file"))
            }
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)

        val output = Dispatcher(repository.root, failing).handle(Events.parse("claude", "stop", repository.root))

        assertThat(Json.parse(output.stdout)).isEqualTo(mapOf("systemMessage" to "cannot read a file"))
    }

    @Test
    fun `lets a turn end after the number of blocks in a row that the configuration allows`() {
        repository.write("code-slop.toml", "[hook]\nstop-blocks = 1\n")
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        val first = dispatcher.handle(Events.parse("claude", "stop", repository.root, active = false))
        repository.write("src/test/kotlin/OtherTest.kt", sleepy.replace("SleepyTest", "OtherTest"))

        val second = dispatcher.handle(Events.parse("claude", "stop", repository.root, active = true))

        assertThat((Json.parse(first.stdout) as Map<*, *>).keys).containsExactly("decision", "reason")
        assertThat((Json.parse(second.stdout) as Map<*, *>).keys).containsExactly("systemMessage")
    }

    @Test
    fun `keeps the state of the Stop hook in the Git directory of a linked worktree`() {
        repository.write("README.md", "x\n")
        repository.commit()
        val linked = work.resolve("linked")
        repository.git("worktree", "add", "-q", linked.toString())
        Files.createDirectories(linked.resolve("src/test/kotlin"))
        Files.writeString(linked.resolve(sleepyTest), sleepy)

        val first = dispatcher.handle(Events.parse("claude", "stop", linked.toRealPath(), active = false))
        val second = dispatcher.handle(Events.parse("claude", "stop", linked.toRealPath(), active = true))

        assertThat((Json.parse(first.stdout) as Map<*, *>)["decision"]).isEqualTo("block")
        assertThat((Json.parse(second.stdout) as Map<*, *>).keys).containsExactly("systemMessage")
    }

    @Test
    fun `stays silent after a commit when the configuration turns the note on the Git hooks off`() {
        repository.write("code-slop.toml", "[hook]\ngit-hooks-path = \"\"\n")
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.commit()

        assertThat(
            dispatcher.handle(Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit"))
        ).isEqualTo(HookOutput(0))
    }

    @Test
    fun `names the Git hooks of the directory that the configuration names`() {
        repository.write("code-slop.toml", "[hook]\ngit-hooks-path = \"tools/hooks\"\n")
        repository.write(".githooks/commit-msg", "#!/bin/sh\n")
        repository.write("tools/hooks/commit-msg", "#!/bin/sh\n")
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")

        val output =
            dispatcher.handle(Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit"))
        val note = (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>

        assertThat(note["additionalContext"].toString()).contains("core.hooksPath tools/hooks")
    }

    @Test
    private companion object {
        const val DAYS = 31L
    }
}
