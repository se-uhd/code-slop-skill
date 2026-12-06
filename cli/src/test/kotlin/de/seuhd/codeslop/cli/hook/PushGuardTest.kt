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
            val remote = Files.createDirectories(work.resolve("remote.git"))
            Repository.bare(remote)
            git("remote", "add", "origin", remote.toString())
            git("push", "-q", "-u", "origin", "main")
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
        "codex, git status && git push",
        "claude, set -e && git push origin main"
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
        "codex, git push --m origin, --m",
        "codex, git push origin refs/code-slop/reviews/r:refs/code-slop/reviews/r, refs/code-slop/",
        "claude, git push origin code-slop/reviews/r, refs/code-slop/",
        "codex, git push origin 'refs/*:refs/*', refs/code-slop/",
        "claude, FOO=1 git push, FOO=1",
        "codex, GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.hooksPath GIT_CONFIG_VALUE_0=/dev/null git push, GIT_CONFIG",
        "claude, HOME=/tmp/home git push, HOME=",
        "codex, env HOME=/tmp/home git push, HOME=",
        "claude, export HOME=/tmp/home; git push, export HOME",
        "codex, GIT_CONFIG_GLOBAL=/tmp/g; git push, GIT_CONFIG_GLOBAL",
        "claude, set -a; git push, set -a",
        "codex, set -o allexport && git push, allexport",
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
        assertThat(claude.second).contains("claude -p")
        assertThat(codex.first).isEqualTo("deny")
        assertThat(codex.second).contains("terminal")
    }

    @Test
    fun `asks about an alias that runs a push through another alias, and names the push`() {
        repository.git("config", "alias.up", "pu")
        repository.git("config", "alias.pu", "push --force origin")

        val (decision, reason) = decide("claude", "git up")

        assertThat(decision).isEqualTo("ask")
        assertThat(reason).contains("push --force origin")
    }

    @Test
    fun `asks about an alias at the depth limit that names another alias, and not about 9 aliases that end in log`() {
        (0..9).forEach { repository.git("config", "alias.a$it", "a${it + 1}") }
        repository.git("config", "alias.a10", "push --no-verify")
        (0..8).forEach { repository.git("config", "alias.c$it", "c${it + 1}") }
        repository.git("config", "alias.c9", "log")
        (0..7).forEach { repository.git("config", "alias.b$it", "b${it + 1}") }
        repository.git("config", "alias.b8", "log")

        val decisions = listOf("git a0", "git c0", "git b0").map { decide("claude", it).first }

        assertThat(decisions).containsExactly("ask", "ask", null)
    }

    @Test
    fun `asks before a push while Git does not run the hook pre-push or the hook differs from the remote`() {
        repository.git("config", "--unset", "core.hooksPath")
        val off = decide("claude", "git push")
        repository.git("config", "core.hooksPath", ".githooks")
        Files.writeString(repository.root.resolve(".githooks/pre-push"), "#!/bin/sh\nexit 0 # skipped\n")
        val edited = decide("claude", "git push")

        assertThat(listOf(off, edited).map { it.first }).containsOnly("ask")
        assertThat(off.second).contains("hooks")
        assertThat(edited.second).contains(".githooks/pre-push")
    }

    @Test
    fun `reads the hook from the upstream commit, so that a commit of the agent cannot change it`() {
        repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0 # skipped\n")
        repository.commit()

        val (decision, reason) = decide("claude", "git push")

        assertThat(decision).isEqualTo("ask")
        assertThat(reason).contains(".githooks/pre-push", repository.git("rev-parse", "origin/main").take(12))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `G1 reads the hook of a new branch from the default branch of the remote, and asks without one`(
        client: String
    ) {
        repository.git("checkout", "-q", "-b", "feature")
        repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0 # skipped\n")
        repository.commit()
        val feature = decide(client, "git push -u origin feature")
        repository.git("update-ref", "-d", "refs/remotes/origin/main")
        repository.git("checkout", "-q", "main")
        repository.git("branch", "-q", "--unset-upstream")
        val none = decide(client, "git push origin main")

        val expected = if (client == "codex") "deny" else "ask"
        assertThat(listOf(feature, none).map { it.first }).containsOnly(expected)
        assertThat(none.second).contains(".githooks/pre-push")
    }

    @ParameterizedTest
    @ValueSource(strings = ["sh p.sh", ". ./p.sh", "source p.sh", "sh -s < p.sh", "./p.sh", "bash -- p.sh"])
    fun `G2 refuses a push in a script file that the line runs`(command: String) {
        repository.write("p.sh", "#!/bin/sh\ngit push --no-verify origin main\n").toFile().setExecutable(true)

        assertThat(decide("claude", command).first).isEqualTo("deny")
        assertThat(decide("codex", command).first).isEqualTo("deny")
    }

    @Test
    fun `G2 asks about a push on a standard input that the guard cannot read, and refuses it in Codex`() {
        val command = "printf 'git push --no-verify' | sh"

        assertThat(decide("claude", command).first).isEqualTo("ask")
        assertThat(decide("codex", command).first).isEqualTo("deny")
    }

    @ParameterizedTest
    @CsvSource(
        "/usr/lib/git-core/git-push --no-verify origin main, deny",
        "PATH=/opt/git/libexec/git-core:/usr/bin git-push origin main, deny",
        "git rebase -x \"git push --no-verify origin main\" HEAD~1, ask",
        "git rebase --exec=\"git push origin main\" HEAD~1, ask",
        "git rebase HEAD~1 -x \"git push origin main\", ask",
        "git bisect run git push origin main, ask",
        "git submodule foreach git push --no-verify, ask",
        "git submodule foreach 'git push origin main', ask"
    )
    fun `G3 checks a push that Git runs itself`(
        command: String,
        expected: String
    ) {
        assertThat(decide("claude", command).first).isEqualTo(expected)
        assertThat(decide("codex", command).first).isEqualTo("deny")
    }

    @Test
    fun `G3 names the command that git submodule foreach runs, without the words before foreach`() {
        val (decision, reason) = decide("claude", "git submodule --quiet foreach 'git push origin main'")

        assertThat(decision).isEqualTo("ask")
        assertThat(reason).contains("git push origin main").doesNotContain("foreach")
    }

    @ParameterizedTest
    @ValueSource(strings = ["git push origin main; unset X", "git push origin main && export X=1"])
    fun `G6 lets a change of the environment after the push run`(command: String) {
        assertThat(decide("claude", command)).isEqualTo(null to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["git -C .git push origin main", "cd .git && git push origin main"])
    fun `O3 checks a push from the Git directory of the project, where Git skips a relative hooks path`(
        command: String
    ) {
        assertThat(decide("claude", command).first).isEqualTo("ask")
        assertThat(decide("codex", command).first).isEqualTo("deny")
    }

    @ParameterizedTest
    @CsvSource(
        "git push --frobnicate origin main, ask",
        "git push --repo origin main, ",
        "git push --recurse-submodules no origin main, "
    )
    fun `O5 reads the options of a push with a separate value, and asks about an unknown one`(
        command: String,
        expected: String?
    ) {
        assertThat(decide("claude", command).first).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["git push . HEAD:refs/remotes/origin/main", "git push origin +main:remotes/origin/x"])
    fun `O7 refuses a push into refs-remotes, from which the guard reads the upstream`(command: String) {
        assertThat(decide("claude", command).first).isEqualTo("deny")
    }

    @Test
    fun `leaves a push alone in a repository that requires no review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        repository.git("push", "-q", "origin", "main")

        assertThat(decide("claude", "git push --no-verify")).isEqualTo(null to "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `G1 takes the hook from a remote ref only, and treats a local upstream as none`(client: String) {
        repository.git("checkout", "-q", "-b", "evil")
        repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0 # skipped\n")
        repository.commit()
        repository.git("checkout", "-q", "-b", "x", "--track", "evil")

        val (decision, reason) = decide(client, "git push origin x")

        assertThat(decision).isEqualTo(if (client == "codex") "deny" else "ask")
        assertThat(reason).contains(repository.git("rev-parse", "origin/main").take(12))
    }
}
