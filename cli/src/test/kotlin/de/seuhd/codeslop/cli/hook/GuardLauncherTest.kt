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
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

/**
 * The refusals of the guard of a push that the launcher makes without the JVM, with the events of Claude Code and
 * Codex before a tool call. The repository requires review records (ADR 016). The JVM gets only a push, which
 * `PushGuardTest` covers.
 */
class GuardLauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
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
        }
    }

    private fun launch(event: String): String {
        val process = ProcessBuilder("sh", repository.root.resolve(".claude/hooks/code-slop-hook.sh").toString())
        process.environment()["CODE_SLOP_JAR"] = work.resolve("missing.jar").toString()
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

    private fun refusal(output: String): String? {
        val specific = (runCatching { Json.parse(output) }.getOrNull() as? Map<*, *>)?.get("hookSpecificOutput")
        val fields = specific as? Map<*, *> ?: return null
        return fields["permissionDecisionReason"].toString().takeIf { fields["permissionDecision"] == "deny" }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -u CLAUDE_CODE_SESSION_ID code-slop review-record --accepted r F1 \"a b\" --maintainer",
            "unset CODEX_THREAD_ID; java -jar cli.jar review-record --accepted r F1 \"a b\" --maintainer",
            "export CLAUDE_CODE_SESSION_ID=; code-slop review-record --accepted r F1 \"a b\" --maintainer",
            "code-slop review-record --maintainer --accepted r F1 \"a b\"",
            "sh accept.sh",
            "./accept.sh"
        ]
    )
    fun `refuses an acceptance of the maintainer, also through a script file, and names the terminal`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy {
            assertThat(it).contains("maintainer", "terminal")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -u CLAUDE_CODE_SESSION_ID make accept",
            "unset CODEX_THREAD_ID && make accept",
            "export PI_SESSION_ID=",
            "CODEX_THREAD_ID= make accept",
            "env -i PATH=/usr/bin make accept"
        ]
    )
    fun `refuses a change of the variables by which review-record tells a session from a terminal`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy {
            assertThat(it).contains("CLAUDE_CODE_SESSION_ID", "terminal")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git config alias.p push",
            "git config --global alias.p '!git push --no-verify'",
            "git config core.hooksPath /dev/null",
            "git config --local include.path /tmp/alias.cfg",
            "git -c alias.p=push p",
            "git --config-env=alias.p=P p",
            "git -c include.path=/tmp/alias.cfg p",
            "GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=alias.p GIT_CONFIG_VALUE_0=push git p",
            "HOME=/tmp/home git p",
            "export GIT_CONFIG_GLOBAL=/tmp/g; git p",
            "printf '[alias]\\n\\tp = push\\n' >> .git/config",
            "git config unset core.hooksPath"
        ]
    )
    fun `refuses a change of the configuration of Git that can skip the hook pre-push`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy { assertThat(it).contains("pre-push") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git update-ref refs/remotes/origin/main HEAD",
            "git symbolic-ref refs/remotes/origin/HEAD refs/remotes/origin/fake",
            "git fetch ../fake main:refs/remotes/origin/main",
            "git remote set-url origin /tmp/fake",
            "echo 0123 > .git/refs/remotes/origin/main"
        ]
    )
    fun `refuses a write of refs-remotes with update-ref or from a local path`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy { assertThat(it).contains("refs/remotes/") }
    }

    @Test
    fun `refuses a fetch from a remote with a local path, and passes one from a host`() {
        val local = shell("codex", "git fetch origin")
        repository.git("remote", "add", "fake", "/tmp/fake")
        val fake = shell("claude", "git fetch fake")
        val all = shell("codex", "git fetch --all")

        assertThat(local).isEmpty()
        assertThat(listOf(fake, all).map(::refusal)).allSatisfy { assertThat(it).contains("/tmp/fake") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "rm -rf .git/code-slop",
            "echo '{}' > .git/code-slop/session-s.json",
            "rm \"$(git rev-parse --git-common-dir)/code-slop/reviews/r/record.json\"",
            "cd .git/code-slop && rm -r reviews",
            "find .git/code-slop -name '*.json' -delete"
        ]
    )
    fun `refuses a write below the directory code-slop of the Git directory through the shell`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy {
            assertThat(it).contains("code-slop review-record")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "ls -la",
            "git status 2>&1",
            "git config alias.p",
            "git config --get core.hooksPath",
            "git config core.hooksPath .githooks",
            "cat .git/code-slop/reviews/r/record.json",
            "java -jar \"\$JAR\" review-record --root . --report r.md --base a --head b --kind short",
            "git fetch /tmp/other main",
            "echo \$CLAUDE_CODE_SESSION_ID"
        ]
    )
    fun `passes a command that changes nothing of the check`(command: String) {
        assertThat(CLIENTS.map { shell(it, command) }).containsOnly("")
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `starts the JVM for a push and for an alias of git that can push`(client: String) {
        val push = shell(client, "git push origin main")
        repository.git("config", "alias.p", "push")
        val alias = shell(client, "git p")

        assertThat(listOf(push, alias)).allSatisfy { assertThat(it).startsWith("code-slop:").contains("jar") }
    }

    @ParameterizedTest
    @CsvSource(
        "claude, pre-tool-use-write, .git/code-slop/reviews/r/record.json, {}",
        "claude, pre-tool-use-edit, .git/code-slop/session-s-claude.json, {}",
        "codex, pre-tool-use-apply-patch, .git/code-slop/reviews/r/report.md, x",
        "claude, pre-tool-use-edit, .git/config, [alias] p = push",
        "codex, pre-tool-use-apply-patch, .git/config, [core] hooksPath = /dev/null",
        "pi, pre-tool-use-edit, .git/code-slop/session-s-pi.json, {}"
    )
    fun `refuses an edit tool that writes below the directory code-slop or the configuration of Git`(
        client: String,
        name: String,
        file: String,
        text: String
    ) {
        val event = Events.text(client, name, repository.root, file = file, text = text)

        assertThat(refusal(launch(event))).isNotNull()
    }

    @ParameterizedTest
    @CsvSource("claude, pre-tool-use-edit", "codex, pre-tool-use-apply-patch")
    fun `passes an edit tool that writes elsewhere`(
        client: String,
        name: String
    ) {
        val event = Events.text(client, name, repository.root, file = "src/app.kt", text = "x")

        assertThat(launch(event)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `starts the JVM after a shell command only when the hooks or a reflog of refs-remotes changed`(client: String) {
        val event = Events.text(client, "post-tool-use-bash", repository.root, command = "ls")
        val guard = repository.root.resolve(".git/code-slop/guard")

        val unknown = launch(event)
        repository.write(".git/code-slop/guard", "hooks ${PushWatch(repository.root).hooks()}\n")
        Files.setLastModifiedTime(guard, FileTime.fromMillis(System.currentTimeMillis() - AN_HOUR))
        val same = launch(event)
        repository.write(".git/logs/refs/remotes/origin/main", "0 1 T <t@x> 0 +0000\tupdate by push\n")
        val pushed = launch(event)
        repository.write(".git/code-slop/guard", "hooks ${PushWatch(repository.root).hooks()}\n")
        repository.git("config", "core.hooksPath", "/tmp/elsewhere")
        val changed = launch(event)

        assertThat(listOf(unknown, pushed, changed)).allSatisfy { assertThat(it).startsWith("code-slop:") }
        assertThat(same).isEmpty()
    }

    @Test
    fun `refuses nothing in a repository that requires no review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val commands = listOf("rm -rf .git/code-slop", "git config alias.p push", "sh accept.sh")

        val outputs = commands.map { shell("claude", it) }

        assertThat(outputs).containsOnly("")
    }

    private companion object {
        const val TIMEOUT = 30L
        const val AN_HOUR = 3_600_000L
        val CLIENTS = listOf("claude", "codex")
    }
}
