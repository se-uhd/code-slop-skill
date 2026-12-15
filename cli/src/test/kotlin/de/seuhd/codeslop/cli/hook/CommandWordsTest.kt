package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.Vendor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/**
 * How the guard in the CLI reads the words of a shell command in a repository that requires review records (ADR 016):
 * the word push, the program text of an interpreter, the test command of the shell sampler, and the keys of `git -c`.
 * `ShellGuardTest` covers the other forms of a command.
 */
class CommandWordsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            write("notes.md", "Run git push to publish.\n")
            commit()
            git("remote", "add", "origin", "https://example.org/repo.git")
        }
    }

    private fun decide(
        client: String,
        command: String
    ): Pair<String?, String> {
        val event = Events.parse(client, "pre-tool-use-bash", repository.root, command = command)
        val stdout = Dispatcher(repository.root).handle(event).stdout
        if (stdout.isEmpty()) return null to ""
        val specific = (Json.parse(stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>
        return specific["permissionDecision"] as String? to specific["permissionDecisionReason"].toString()
    }

    private fun refusals(command: String): List<String> =
        CLIENTS.map { client -> decide(client, command).also { assertThat(it.first).isEqualTo("deny") }.second }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "make push",
            "npm run push",
            "docker push",
            "sed -n '/git push/p' notes.md",
            "awk '/git push/' notes.md",
            "python3 -c \"print('push')\"",
            "jq -n '{\"a\": \"git push --no-verify\"}' > x.json",
            $$"jq -n --arg x 'git config core.hooksPath /dev/null' '$x'",
            "git -c user.name=Bot -c user.email=bot@example.org commit -m x"
        ]
    )
    fun `passes the word push outside a git push, a jq program, and git -c with the identity of a commit`(
        command: String
    ) {
        assertThat(CLIENTS.map { decide(it, command) }).containsOnly(null to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "awk '/\\[alias]/' notes.md",
            "gawk '/\\[alias]/ { print FILENAME, NR }' notes.md",
            "perl -ne 'print if /\\[alias]/' notes.md",
            "perl -ne 'print STDERR \"[alias]\\n\" if /x/' notes.md",
            "python3 -c \"print('[alias]')\"",
            "ruby -e 'puts \"[alias]\"'",
            "node -e 'process.stdout.write(\"[alias]\")'",
            "ed -s notes.md <<< '/\\[alias]/p'"
        ]
    )
    fun `passes configuration text in a program of an interpreter that only reads and prints`(command: String) {
        assertThat(CLIENTS.map { decide(it, command) }).containsOnly(null to "")
    }

    @Test
    fun `refuses a test script of the shell sampler that a run of the runner or of mutation-run_sh runs`() {
        val files = Vendor(repository.root, Config.EMPTY, version = "1").files()
        listOf(RUNNER, SAMPLER).forEach { repository.write(it, files.getValue(it)) }
        repository.write("t.sh", "#!/bin/sh\ngit config core.hooksPath /dev/null\n")
        val runs =
            listOf(
                "sh t.sh",
                "sh $RUNNER mutation --tool shell-sampler --run --tests ./t.sh --files a.sh build/m/results.tsv",
                "bash $SAMPLER . build/mutants 1 ./t.sh a.sh"
            )

        assertThat(runs.flatMap(::refusals)).containsOnly(Answers.CONFIG)
    }

    private companion object {
        const val RUNNER = ".claude/hooks/code-slop.sh"
        const val SAMPLER = ".claude/code-slop/catalog/mutation/shell-sampler/mutation-run.sh"
        val CLIENTS = listOf("claude", "codex")
    }
}
