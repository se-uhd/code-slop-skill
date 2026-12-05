package de.seuhd.codeslop.cli.hook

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

/**
 * The guard of a push in the CLI, with the events of Claude Code and Codex before a shell command, in a repository that
 * requires review records and runs its hook pre-push (ADR 016). The launcher makes the other refusals (`LauncherTest`).
 */
class PushGuardTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            write(".githooks/pre-push", "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
            write("sub/a.txt", "a\n")
            commit()
            git("config", "core.hooksPath", ".githooks")
        }
    }

    private fun decide(
        client: String,
        command: String
    ): Pair<String?, String> {
        val event = Events.parse(client, "pre-tool-use-bash", repository.root, command = command)
        val output = Dispatcher(repository.root).handle(event)
        if (output.stdout.isEmpty()) return null to ""
        val specific = (Json.parse(output.stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>
        return specific["permissionDecision"] as String? to specific["permissionDecisionReason"].toString()
    }

    @ParameterizedTest
    @CsvSource(
        "claude, git push",
        "codex, git push origin main",
        "claude, git push -u origin HEAD:refs/heads/feat",
        "codex, cd sub && git push --force-with-lease origin main",
        "claude, git -C sub push -o ci.skip origin main",
        "codex, git status && git push"
    )
    fun `lets a push in the allowed form run while Git runs the hook pre-push`(
        client: String,
        command: String
    ) {
        assertThat(decide(client, command)).isEqualTo(null to "")
    }

    @ParameterizedTest
    @CsvSource(
        "claude, git push --no-verify, --no-verify",
        "codex, git push --no-veri origin main, --no-veri",
        "claude, git push --mirror origin, --mirror",
        "codex, git push origin refs/code-slop/reviews/r:refs/code-slop/reviews/r, refs/code-slop/",
        "claude, git push origin code-slop/reviews/r, refs/code-slop/",
        "codex, git push origin 'refs/*:refs/*', refs/code-slop/",
        "claude, FOO=1 git push, FOO=1",
        "codex, GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.hooksPath GIT_CONFIG_VALUE_0=/dev/null git push, GIT_CONFIG",
        "claude, HOME=/tmp/home git push, HOME=",
        "codex, env HOME=/tmp/home git push, HOME=",
        "claude, export HOME=/tmp/home; git push, export HOME",
        "codex, GIT_CONFIG_GLOBAL=/tmp/g; git push, GIT_CONFIG_GLOBAL",
        "claude, git -c core.hooksPath=/dev/null push, -c core.hooksPath",
        "codex, git -c include.path=/tmp/alias.cfg push, -c include.path",
        "claude, git --config-env=core.hooksPath=HOOKS push, --config-env",
        "codex, git --git-dir=.git push, --git-dir",
        "claude, bash -c 'git push --no-verify', --no-verify"
    )
    fun `refuses a push that keeps Git from running the hook, in Claude Code and Codex`(
        client: String,
        command: String,
        named: String
    ) {
        val (decision, reason) = decide(client, command)

        assertThat(decision).isEqualTo("deny")
        assertThat(reason).contains(named, "pre-push")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `decides the pushes of the consumers and of the reviews of ADR 016 as the variant names them`(client: String) {
        val lines =
            checkNotNull(javaClass.getResource("/variants/hooks/pushes.txt"))
                .readText()
                .lines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
        val expected = lines.map { (decision) -> if (client == "codex" && decision == "ask") "deny" else decision }

        val decisions = lines.map { (_, command) -> decide(client, command).first ?: "allow" }

        assertThat(decisions).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["git p origin main", "git sp", "git send-pack origin main", $$"git push $FLAGS origin"])
    fun `asks the user about another form of a push in Claude Code, and refuses it in Codex`(command: String) {
        repository.git("config", "alias.p", "push")
        repository.git("config", "alias.sp", "!git push --no-verify")

        val claude = decide("claude", command)
        val codex = decide("codex", command)

        assertThat(claude.first).isEqualTo("ask")
        assertThat(codex.first).isEqualTo("deny")
        assertThat(codex.second).contains("terminal")
    }

    @Test
    fun `asks before a push while Git does not run the hook pre-push or the hook differs from HEAD`() {
        repository.git("config", "--unset", "core.hooksPath")
        val off = decide("claude", "git push")
        repository.git("config", "core.hooksPath", ".githooks")
        Files.writeString(repository.root.resolve(".githooks/pre-push"), "#!/bin/sh\nexit 0 # skipped\n")
        val edited = decide("claude", "git push")

        assertThat(listOf(off, edited).map { it.first }).containsOnly("ask")
        assertThat(off.second).contains("hooks")
        assertThat(edited.second).contains(".githooks/pre-push", "HEAD")
    }

    @Test
    fun `reads the hook from the upstream commit, so that a commit of the agent cannot change it`() {
        val remote = work.resolve("remote.git")
        Files.createDirectories(remote)
        Repository.bare(remote)
        repository.git("remote", "add", "origin", remote.toString())
        repository.git("push", "-q", "-u", "origin", "main")
        repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0 # skipped\n")
        repository.commit()

        val (decision, reason) = decide("claude", "git push")

        assertThat(decision).isEqualTo("ask")
        assertThat(reason).contains("upstream")
    }

    @Test
    fun `leaves a push alone in a repository that requires no review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()

        assertThat(decide("claude", "git push --no-verify")).isEqualTo(null to "")
    }
}
