package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.tests.TestScanCheck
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
        assertThat(output.stderr).contains("$sleepyTest:6: [fixed-sleep]")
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
    fun `scans a helper that a test loads after an edit, with the rules of the test`(client: String) {
        repository.write("tests/greet.bats", "setup() {\n  load helper\n}\n@test \"x\" {\n  same_output\n}\n")
        repository.write("tests/helper.bash", $$"same_output() {\n  [ \"$output\" = \"$output\" ]\n}\n")

        val output = dispatcher.handle(Events.edit(client, repository.root, "tests/helper.bash"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("tests/helper.bash:2: [always-passing-test]")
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
        assertThat(output.stderr).contains("[fixed-sleep]")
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
        assertThat(output.stderr).contains("$path:6: [fixed-sleep]")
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

        assertThat(first.stderr).contains("$sleepyTest:6: [fixed-sleep]")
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

        assertThat(dispatcher.handle(event).stderr).contains("$sleepyTest:6: [fixed-sleep]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the message of a new commit only in a repository that chooses a format`(client: String) {
        val results =
            listOf(null, "[commit]\nbody = \"bullets\"\n").mapIndexed { index, config ->
                val repository = Repository(work.resolve("repo-$index"))
                repository.write("README.md", "x\n")
                config?.let { repository.write("code-slop.toml", it) }
                repository.commit("test: add the files\n\n- Add them")
                repository.write("a.txt", "a\n")
                repository.commit("Add a greeting\n\nThe app greets the user.")
                val event = Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit -m x")
                Dispatcher(repository.root).handle(event)
            }

        assertThat(results.first()).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(results.last().exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(results.last().stderr).contains("type(scope): description")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks a new commit with a plain subject in a repository that chooses one`(client: String) {
        repository.write("code-slop.toml", "[commit]\nsubject = \"plain\"\nmax-subject = 72\nsubject-period = false\n")
        repository.commit("Apply the sixty-fourth review, which ends gate B")

        fun commit() =
            dispatcher.handle(Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit -m x"))

        val plain = commit()
        repository.write("a.txt", "a\n")
        repository.commit("Record the update of the Mac mini and the stop of mmpi.")
        val period = commit()

        assertThat(plain).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(period.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(period.stderr).contains("period").doesNotContain("type(scope)")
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
        assertThat(specific["additionalContext"].toString())
            .contains("core.hooksPath", ".githooks")
            .doesNotContain("mise")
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
    fun `blocks after the edit and at the end of a turn when it cannot read a touched test file`() {
        val large = "src/test/kotlin/LargeTest.kt"
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(large, "class LargeTest\n" + "// x\n".repeat(LARGE_LINES))

        val edit = dispatcher.handle(Events.edit("claude", repository.root, large))
        val output = dispatcher.handle(Events.parse("claude", "stop", repository.root))

        assertThat(edit.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(edit.stderr).contains(large)
        assertThat(decision(output)).isEqualTo("block")
        assertThat(output.stdout).contains(large)
    }

    @Test
    fun `blocks a commit with a test file that the scan cannot read, and names an exclusion instead of an exemption`() {
        val large = "src/test/kotlin/LargeTest.kt"
        val allow = ExemptionExample(Config.EMPTY).directive()
        repository.write(sleepyTest, sleepy)
        repository.commit()
        val commit = Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit -m x")
        val finding = Dispatcher(repository.root).handle(commit)
        repository.write(large, "class LargeTest\n" + "// x\n".repeat(LARGE_LINES))
        repository.commit()

        val unread = Dispatcher(repository.root).handle(commit)

        assertThat(finding.stdout + finding.stderr).contains("[fixed-sleep]", allow)
        assertThat(unread.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(unread.stdout + unread.stderr).contains(large, "[tests] exclude").doesNotContain(allow)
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
    fun `lets a turn end that did not touch a test, whatever the working tree holds`(client: String) {
        repository.write("src/test/kotlin/OldTest.kt", sleepy)
        repository.commit()
        repository.write("src/test/kotlin/OldTest.kt", "$sleepy// half-written by the user\n")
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
    fun `clears the touched tests when the turn ends`() {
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
        assertThat(named.stderr).contains("$script:3:").contains("(comment-is-a-pointer)")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `takes a comment above a variable of an edited script as a doc comment, and one in a function as none`(
        client: String
    ) {
        val script = "deploy.sh"
        repository.write(
            script,
            "#!/usr/bin/env bash\nset -e\n# Root-owned and outside the repository.\n" +
                "ALLOWED_SIGNERS=/etc/seuhd-infra/allowed_signers\nverify() {\n    # Read the key.\n    key=1\n}\n"
        )
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"shell\"]\n")
        repository.commit()

        val output = dispatcher.handle(Events.edit(client, repository.root, script))

        assertThat(output.stderr).contains("$script:6:").doesNotContain("$script:3:")
        assertThat(output.stderr.lines().filter { "(comment-is-a-pointer)" in it }).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the comments of an edited Dockerfile and an edited file of TOML beside their doc comments`(
        client: String
    ) {
        val dockerfile = "tests/Dockerfile"
        val toml = "mise.toml"
        repository.write(dockerfile, "# The image of the tests.\nFROM ubuntu:26.04\n# Install jq.\nRUN apt-get -y jq\n")
        repository.write(toml, "# The tools of the hooks.\n\n[tools]\njava = \"25\" # an exact version\n")
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"dockerfile\", \"toml\"]\n")
        repository.commit()

        val docker = dispatcher.handle(Events.edit(client, repository.root, dockerfile))
        val mise = dispatcher.handle(Events.edit(client, repository.root, toml))

        assertThat(docker.stderr)
            .contains("$dockerfile:3:")
            .contains("(comment-is-a-pointer)")
            .doesNotContain("$dockerfile:1:")
        assertThat(mise.stderr).contains("$toml:4:").contains("(comment-is-a-pointer)").doesNotContain("$toml:1:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the comments of an edited module of jq and an edited unit of systemd beside their doc comments`(
        client: String
    ) {
        val module = "lib/mac-report.jq"
        val unit = "systemd/seuhd-infra-notify-failure@.service"
        repository.write(module, "# The reports of the Macs.\ndef report:\n    # Keep the fields.\n    {schema};\n")
        repository.write(unit, "# Started through OnFailure=.\n[Service]\n# Send the DM.\nType=oneshot\n")
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"jq\", \"systemd\"]\n")
        repository.commit()

        val jq = dispatcher.handle(Events.edit(client, repository.root, module))
        val systemd = dispatcher.handle(Events.edit(client, repository.root, unit))

        assertThat(jq.stderr).contains("$module:3:").contains("(comment-is-a-pointer)").doesNotContain("$module:1:")
        assertThat(systemd.stderr).contains("$unit:3:").contains("(comment-is-a-pointer)").doesNotContain("$unit:1:")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `reports a function without a doc comment in an edited library and not in an edited command`(client: String) {
        val library = "lib/common.sh"
        val command = "bin/notify"
        repository.write(library, "# shellcheck shell=bash\n\n# Logs the message.\nlog() { :; }\nwarn() { :; }\n")
        repository.write(command, "#!/usr/bin/env bash\nmain() { :; }\nmain\n")
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"shell\"]\n")
        repository.commit()

        val edited = dispatcher.handle(Events.edit(client, repository.root, library))
        val script = dispatcher.handle(Events.edit(client, repository.root, command))

        assertThat(edited.stderr).contains("$library:5:").contains("(contract-has-doc-comment)").doesNotContain(":4:")
        assertThat(script).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `leaves the comments of an edited copy that vendor manages to the plugin`(client: String) {
        val copy = ".claude/hooks/code-slop-hook.sh"
        val own = "scripts/a.sh"
        repository.write(copy, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        repository.write(own, "#!/bin/sh\ntrue\n# A narrative comment.\ntrue\n")
        repository.write("code-slop.toml", "[comments]\nlanguages = [\"shell\"]\n")
        repository.commit()

        val copied = dispatcher.handle(Events.edit(client, repository.root, copy))
        val owned = dispatcher.handle(Events.edit(client, repository.root, own))

        assertThat(copied).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(owned.stderr).contains("$own:3:").contains("(comment-is-a-pointer)")
    }

    @Test
    fun `applies the writing rules to the comments of an edited file when the kinds of writing include comment`() {
        val script = "scripts/a.sh"
        repository.write(script, "#!/bin/sh\ntrue\n# The step utilizes the cache.\ntrue\n")
        repository.write("code-slop.toml", "[writing]\nkinds = [\"comment\"]\n")
        repository.commit()

        val output = dispatcher.handle(Events.edit("claude", repository.root, script))

        assertThat(
            output.stderr
        ).contains("$script:3:").contains("(no-inflated-verbs").doesNotContain("(comment-is-a-pointer)")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the messages of the commands that the configuration adds after an edit of a script`(client: String) {
        val script = "bin/backup-gitlab.sh"
        repository.write(script, "#!/bin/sh\nlog \"The backup seamlessly finished\"\necho \"Done\"\n")
        repository.write(
            "code-slop.toml",
            "[writing]\nkinds = [\"message\"]\n[messages]\nlanguages = [\"shell\"]\ncommands = [\"log\"]\n"
        )
        repository.commit()

        val output = dispatcher.handle(Events.edit(client, repository.root, script))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$script:2:").contains("(no-magic-adverbs")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the strings of a file of messages that the configuration names after an edit`(client: String) {
        val texts = "src/extension/texts.ts"
        repository.write(texts, "export const REPLACED = \"Mattermost: another process seamlessly connected.\";\n")
        repository.write(
            "code-slop.toml",
            "[writing]\nkinds = [\"message\"]\n[messages]\nlanguages = [\"typescript\"]\nfiles = [\"src/*/texts.ts\"]\n"
        )
        repository.commit()

        val output = dispatcher.handle(Events.edit(client, repository.root, texts))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$texts:1:").contains("(no-magic-adverbs")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks the comments and messages of an edited script without an extension by its shebang`(client: String) {
        val script = "bin/notify"
        repository.write(
            script,
            "#!/usr/bin/env bash\ntrue\n# The step utilizes the cache.\necho \"Seamlessly sent\"\n"
        )
        repository.write("Makefile", "# The target utilizes the cache.\nall:\n\techo \"Seamlessly built\"\n")
        repository.write(
            "code-slop.toml",
            "[messages]\nlanguages = [\"shell\"]\n[writing]\nkinds = [\"comment\", \"message\"]\n"
        )
        repository.commit()

        val output = dispatcher.handle(Events.edit(client, repository.root, script))
        val makefile = dispatcher.handle(Events.edit(client, repository.root, "Makefile"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr)
            .contains("$script:3:")
            .contains("(no-inflated-verbs")
            .contains("$script:4:")
            .contains("(no-magic-adverbs")
        assertThat(makefile).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `checks a file of messages and a variable of messages in scripts without an extension`(client: String) {
        val texts = "bin/texts"
        val notify = "bin/notify"
        repository.write(texts, "#!/bin/sh\nREADY=\"Seamlessly ready\"\n")
        repository.write(notify, "#!/usr/bin/env bash\nNOTICE=\"The step utilizes the cache\"\nOTHER=\"Seamlessly\"\n")
        repository.write(
            "code-slop.toml",
            "[writing]\nkinds = [\"message\"]\n[messages]\nlanguages = [\"shell\"]\nfiles = [\"bin/texts\"]\n" +
                "variables = [\"NOTICE\"]\n"
        )
        repository.commit()

        val file = dispatcher.handle(Events.edit(client, repository.root, texts))
        val variable = dispatcher.handle(Events.edit(client, repository.root, notify))

        assertThat(file.stderr).contains("$texts:2:").contains("(no-magic-adverbs")
        assertThat(variable.stderr).contains("$notify:2:").contains("(no-inflated-verbs").doesNotContain("$notify:3:")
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
    fun `keeps a test file that a parallel tool call touched while the Stop hook scanned`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write("src/test/kotlin/CleanTest.kt", clean)
        dispatcher.handle(Events.edit("claude", repository.root, "src/test/kotlin/CleanTest.kt"))
        repository.write(sleepyTest, sleepy)
        val parallel =
            object : Check by TestScanCheck() {
                override fun check(request: CheckRequest): CheckResult =
                    TestScanCheck().check(request).also {
                        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
                    }
            }

        val first =
            Dispatcher(
                repository.root,
                tests = parallel
            ).handle(Events.parse("claude", "stop", repository.root))
        val second = dispatcher.handle(Events.parse("claude", "stop", repository.root))

        assertThat(first).isEqualTo(HookOutput(0))
        assertThat(decision(second)).isEqualTo("block")
    }

    @Test
    fun `leaves a touched test file that Git ignores out of the end of the turn`() {
        repository.write(".gitignore", "generated/\n")
        repository.commit()
        val ignored = "generated/src/test/kotlin/SleepyTest.kt"
        listOf(ignored, sleepyTest).forEach {
            repository.write(it, sleepy)
            dispatcher.handle(Events.edit("claude", repository.root, it))
        }

        val output = dispatcher.handle(Events.parse("claude", "stop", repository.root))

        assertThat(output.stdout).contains("$sleepyTest:6: [fixed-sleep]").doesNotContain("generated/")
    }

    @Test
    fun `deletes the state files that the hooks wrote for a session that ended a month ago`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        dispatcher.handle(Events.edit("claude", repository.root, sleepyTest))
        dispatcher.handle(Events.parse("claude", "stop", repository.root))
        val state = Session.stateDir(repository.root.resolve(".git"))
        val old = Files.list(state).use { files -> files.filter { it.fileName.toString() != "lock" }.toList() }
        old.forEach { Files.setLastModifiedTime(it, FileTime.from(Instant.now().minus(Duration.ofDays(DAYS)))) }

        dispatcher.handle(Events.parse("claude", "user-prompt-submit", repository.root).copy(sessionId = "other"))

        assertThat(old).hasSizeGreaterThanOrEqualTo(2).allMatch { Files.notExists(it) }
    }

    private companion object {
        const val DAYS = 31L
        const val LARGE_LINES = 500_001
    }
}
