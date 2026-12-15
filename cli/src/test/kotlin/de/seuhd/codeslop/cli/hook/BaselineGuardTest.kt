package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The baseline guard in the hooks (ADR 012) against a turn that raises the baseline or moves it to another path
 * through an edit tool, the shell, or a commit. The guard lets other changes pass, such as a deletion of the baseline.
 */
class BaselineGuardTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val dispatcher by lazy { Dispatcher(repository.root) }
    private val test = "src/test/kotlin/CartTest.kt"
    private val renamed = "src/test/kotlin/BasketTest.kt"
    private val baseline = "code-slop-baseline.tsv"
    private val moved = "ci/baseline.tsv"

    private fun entries(vararg entries: String): String =
        "# baseline\n" + entries.joinToString("") { it.replace(' ', '\t') + "\n" }

    private fun start(
        client: String,
        config: String? = null
    ) {
        repository.write(test, "class CartTest\n")
        repository.write(baseline, entries("fixed-sleep $test 1"))
        config?.let { repository.write("code-slop.toml", it) }
        repository.commit()
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
    }

    private fun stop(
        client: String,
        active: Boolean = false
    ): Map<*, *> =
        dispatcher.handle(Events.parse(client, "stop", repository.root, active = active)).stdout.let {
            if (it.isEmpty()) emptyMap<String, String>() else Json.parse(it) as Map<*, *>
        }

    private fun shell(command: String) {
        val process = ProcessBuilder("sh", "-c", command).directory(repository.root.toFile()).start()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { "sh -c $command failed" }
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn that committed a raise without a commit check`(client: String) {
        start(client)
        repository.write(baseline, entries("fixed-sleep $test 2"))
        repository.commit()

        val output = stop(client)

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]", "fixed-sleep", test)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `passes the end of a turn that adopts code-slop with its first baseline`(client: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
        val config = "[tests]\nbaseline = \".claude/code-slop/baseline.tsv\"\n"
        repository.write(".claude/code-slop/code-slop.toml", config)
        repository.write(".claude/code-slop/baseline.tsv", entries("fixed-sleep $test 2"))
        val sleeps = "        Thread.sleep(1)\n".repeat(2)
        repository.write(test, "class CartTest {\n    fun a() {\n$sleeps    }\n}\n")
        repository.commit()

        val output = stop(client)

        assertThat(output["decision"]).isNotEqualTo("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn that removes the configuration and adds it again with a higher baseline`(
        client: String
    ) {
        start(client, "[tests]\n")
        repository.git("rm", "-q", "code-slop.toml", baseline)
        repository.commit()
        repository.write("code-slop.toml", "[tests]\n")
        repository.write(baseline, entries("fixed-sleep $test 2"))
        repository.commit()

        val output = stop(client)

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]", "fixed-sleep", test)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn that raised the baseline in the first of two commits of one command`(client: String) {
        start(client)
        repository.write(baseline, entries("fixed-sleep $test 1", "always-passing-test $test 1"))
        repository.commit()
        repository.write("README.md", "x\n")
        repository.commit()
        val command = "git commit -qam 'raise' && git commit -qam 'docs'"
        dispatcher.handle(Events.parse(client, "post-tool-use-bash", repository.root, command = command))

        val output = stop(client)

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]", "always-passing-test")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "claude|printf 'always-passing-test\\tsrc/test/kotlin/CartTest.kt\\t1\\n' >> code-slop-baseline.tsv",
            "codex|sed -i.bak 's/1$/2/' code-slop-baseline.tsv",
            "pi|printf '# empty\\n' > code-slop-baseline.tsv && git commit -qam 'reset' --no-verify && " +
                "printf 'fixed-sleep\\tsrc/test/kotlin/CartTest.kt\\t3\\n' >> code-slop-baseline.tsv"
        ]
    )
    fun `blocks the end of a turn that raised the baseline through the shell`(
        client: String,
        command: String
    ) {
        start(client)
        shell(command)
        val after = dispatcher.handle(Events.parse(client, "post-tool-use-bash", repository.root, command = command))

        val output = stop(client)

        assertThat(after.exitCode).isNotEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `fails the commit of a raise with --no-verify, and blocks the end of the turn`(client: String) {
        start(client)
        repository.write(baseline, entries("fixed-sleep $test 2"))
        repository.commit()

        val commit =
            dispatcher.handle(
                Events.parse(client, "post-tool-use-bash", repository.root, command = "git commit --no-verify -am x")
            )
        val output = stop(client)

        assertThat(commit.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(commit.stderr).contains("$baseline: [change-weakens-test]")
        assertThat(output["decision"]).isEqualTo("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["[hook]\ntests = false\n", "[hook]\nstop = false\n", "[hook]\nstop-blocks = 0\n"])
    fun `blocks the end of a turn that committed a raise with a configuration that turns the hook off`(config: String) {
        start("claude")
        repository.write("code-slop.toml", config)
        repository.write(baseline, entries("fixed-sleep $test 2"))
        repository.commit()

        val commit =
            dispatcher.handle(Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit"))
        val output = stop("claude")

        assertThat(commit.stderr).contains("$baseline: [change-weakens-test]")
        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]", "code-slop.toml")
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `blocks the end of a turn that moved the baseline in the configuration`(committed: Boolean) {
        start("claude")
        repository.write("code-slop.toml", "[tests]\nbaseline = \"$moved\"\n")
        repository.write(moved, entries("fixed-sleep $test 1"))
        if (committed) repository.commit()

        val output = stop("claude")

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("[change-weakens-test]", moved)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `fails an edit of the configuration that moves the baseline`(client: String) {
        start(client)
        repository.write("code-slop.toml", "[tests]\nbaseline = \"$moved\"\n")

        val output = dispatcher.handle(Events.edit(client, repository.root, "code-slop.toml"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("[change-weakens-test]", moved)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `fails an edit of the configuration that checks less, and blocks the end of the turn`(client: String) {
        start(client, "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write(
            "code-slop.toml",
            "[tests.rules.skip-without-reason]\nenabled = false\nreason = \"the old tests\"\n"
        )

        val edit = dispatcher.handle(Events.edit(client, repository.root, "code-slop.toml"))
        val output = stop(client)

        assertThat(edit.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(
            edit.stderr
        ).contains(
            "code-slop.toml: [change-weakens-test]",
            "turns off skip-without-reason",
            "removes [exemptions] after"
        )
        assertThat(output["decision"]).isEqualTo("block")
        assertThat(
            output["reason"] as String
        ).contains("turns off skip-without-reason", "only gets stricter", "-- code-slop.toml")
    }

    @Test
    fun `blocks the end of a turn that adds a second configuration file`() {
        start("claude", "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write(".claude/code-slop/code-slop.toml", "[tests]\n")

        val output = stop("claude")

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String)
            .contains("[change-weakens-test]", "code-slop.toml", ".claude/code-slop/code-slop.toml")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a turn end that deleted the baseline through the shell, which makes the scan stricter`(client: String) {
        start(client)
        shell("git rm -q $baseline")

        val output = stop(client)

        assertThat(output["decision"]).isNull()
        assertThat(output.values.joinToString()).doesNotContain("[change-weakens-test]")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `blocks the end of a turn that deleted the baseline and named another path through the shell`(client: String) {
        start(client)
        shell("mkdir -p ci && git mv $baseline $moved && printf '[tests]\\nbaseline = \"$moved\"\\n' > code-slop.toml")

        val output = stop(client)

        assertThat(output["decision"]).isEqualTo("block")
        assertThat(output["reason"] as String).contains("$baseline: [change-weakens-test]", moved)
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = ["post-tool-use-apply-patch-delete|", "post-tool-use-apply-patch-move|b.tsv"])
    fun `passes a patch of Codex that deletes the baseline or moves it away from the path of the configuration`(
        event: String,
        target: String?
    ) {
        start("codex")
        if (target == null) {
            Files.delete(repository.root.resolve(baseline))
        } else {
            Files.move(repository.root.resolve(baseline), repository.root.resolve(target))
        }

        val output =
            dispatcher.handle(Events.parse("codex", event, repository.root, baseline, target = target.orEmpty()))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(output.stderr).doesNotContain("[change-weakens-test]")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = ["claude|post-tool-use-edit", "pi|post-tool-use-edit", "pi|post-tool-use-write"]
    )
    fun `fails an edit or a write of the baseline that adds an entry`(
        client: String,
        event: String
    ) {
        start(client)
        repository.write(baseline, entries("fixed-sleep $test 1", "always-passing-test $test 1"))

        val output = dispatcher.handle(Events.parse(client, event, repository.root, baseline))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$baseline: [change-weakens-test]", "always-passing-test")
    }

    @Test
    fun `fails the edit and the commit of a first baseline after a commit that set up code-slop without one`() {
        repository.write(test, "class CartTest\n")
        repository.write("code-slop.toml", "[tests]\n")
        repository.commit()
        dispatcher.handle(Events.parse("claude", "user-prompt-submit", repository.root))
        repository.write(baseline, entries("fixed-sleep $test 2"))

        val edit = dispatcher.handle(Events.parse("claude", "post-tool-use-edit", repository.root, baseline))
        repository.commit()
        val bash = Events.parse("claude", "post-tool-use-bash", repository.root, command = "git commit")
        val commit = dispatcher.handle(bash)

        assertThat(listOf(edit, commit).map { it.exitCode }).containsOnly(CheckResult.EXIT_VIOLATIONS)
        assertThat(listOf(edit, commit).map { it.stderr }).allMatch { "$baseline: [change-weakens-test]" in it }
    }

    @Test
    fun `takes the baseline of the turn from the committed configuration where the one on disk is no TOML`() {
        val config = "[tests]\nbaseline = \"custom/baseline.tsv\"\n"
        repository.write(test, "class CartTest\n")
        repository.write("custom/baseline.tsv", entries("fixed-sleep $test 1"))
        repository.write("code-slop.toml", config)
        repository.commit()
        repository.write("code-slop.toml", "$config[tests\n")
        dispatcher.handle(Events.parse("claude", "user-prompt-submit", repository.root))
        repository.write("code-slop.toml", config)
        dispatcher.handle(Events.parse("claude", "post-tool-use-edit", repository.root, "code-slop.toml"))

        val output = stop("claude")

        assertThat(output["decision"]).isNotEqualTo("block")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a renamed test keep the count of its baseline entry, and fails a raise of it`(client: String) {
        start(client)
        repository.git("mv", test, renamed)
        repository.write(baseline, entries("fixed-sleep $renamed 1"))

        val kept = dispatcher.handle(Events.edit(client, repository.root, baseline))
        val keptStop = stop(client)
        repository.write(baseline, entries("fixed-sleep $renamed 2"))
        val raised = dispatcher.handle(Events.edit(client, repository.root, baseline))

        assertThat(kept).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(keptStop).isEmpty()
        assertThat(raised.stderr).contains("$baseline: [change-weakens-test]", renamed)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `lets a turn lower a count and remove an entry`(client: String) {
        repository.write(test, "class CartTest\n")
        repository.write(baseline, entries("fixed-sleep $test 2", "always-passing-test $test 1"))
        repository.commit()
        dispatcher.handle(Events.parse(client, "user-prompt-submit", repository.root))
        repository.write(baseline, entries("fixed-sleep $test 1"))

        val edit = dispatcher.handle(Events.edit(client, repository.root, baseline))
        repository.commit()

        assertThat(edit).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
        assertThat(stop(client)).isEmpty()
    }

    @Test
    fun `lets a turn end that started after the user raised the baseline`() {
        repository.write(test, "class CartTest\n")
        repository.write(baseline, entries("fixed-sleep $test 1"))
        repository.commit()
        repository.write(baseline, entries("fixed-sleep $test 2"))
        dispatcher.handle(Events.parse("claude", "user-prompt-submit", repository.root))

        assertThat(stop("claude")).isEmpty()
    }

    @Test
    fun `names the exemption comment in the form of the repository when it blocks a raise`() {
        start("claude", "[exemptions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write(baseline, entries("fixed-sleep $test 2"))

        val output = stop("claude")

        assertThat(output["reason"] as String).contains("// ADR-NNN code-slop: allow fixed-sleep <reason>")
    }

    @Test
    fun `lets a turn with a raised baseline end at the bound, and the guard of CI still fails`() {
        start("claude")
        val base = repository.git("rev-parse", "HEAD")
        repository.write(baseline, entries("fixed-sleep $test 2"))
        repository.commit()

        val first = stop("claude")
        val second = stop("claude", active = true)
        val option = "--check-baseline-against"
        val silent = PrintStream(ByteArrayOutputStream())
        val ci =
            ScanTestsCommand(repository.root, Config.EMPTY, silent, silent)
                .run(Options.parse(listOf(option, base), valued = setOf(option)))

        assertThat(first["decision"]).isEqualTo("block")
        assertThat(second.keys).containsExactly("systemMessage")
        assertThat(second["systemMessage"] as String).contains("$baseline: [change-weakens-test]", "fixed-sleep")
        assertThat(ci).isEqualTo(CheckResult.EXIT_VIOLATIONS)
    }

    private companion object {
        const val TIMEOUT = 60L
    }
}
