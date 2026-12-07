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
 * The refusals of the guard of a push that the launcher makes without the JVM, with the events of Claude Code and
 * Codex before a tool call. The repository requires review records (ADR 016). The JVM gets only a push, which
 * `PushGuardTest` covers.
 */
class GuardLauncherTest {
    @TempDir
    lateinit var work: Path

    private val launcher: Path =
        Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/hooks/code-slop-hook.sh")

    private val repository by lazy { project(work.resolve("repo")) }

    // A repository in [dir] that requires review records, with a copy of the launcher in .claude/hooks/
    private fun project(dir: Path): Repository =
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
        }

    private fun launch(
        event: String,
        root: Path = repository.root
    ): String {
        val process = ProcessBuilder("sh", root.resolve(".claude/hooks/code-slop-hook.sh").toString())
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
            $$"java -jar \"$JAR\" review-record --root . --report r.md --base a --head b --kind short",
            "git fetch /tmp/other main",
            $$"echo $CLAUDE_CODE_SESSION_ID"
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
    fun `starts no JVM after a command in a project with a backslash and a tab in its path and the same hooks`() {
        val odd = project(work.resolve("odd\\\tpath")).root
        val event = Events.text("claude", "post-tool-use-bash", odd.toRealPath(), command = "ls")

        val unknown = launch(event, odd)
        startWatch(odd)
        val same = launch(event, odd)

        assertThat(unknown).startsWith("code-slop:")
        assertThat(same).isEmpty()
    }

    @Test
    fun `starts the JVM after a shell command where the upstream commit requires review records and HEAD does not`() {
        repository.git("update-ref", "refs/remotes/origin/main", "HEAD")
        repository.git("branch", "-q", "--set-upstream-to", "origin/main")
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val event = Events.text("claude", "post-tool-use-bash", repository.root, command = "ls")

        val upstream = launch(event)
        repository.git("branch", "-q", "--unset-upstream")
        val neither = launch(event)

        assertThat(upstream).startsWith("code-slop:")
        assertThat(neither).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git branch --unset-upstream",
            "git branch -u origin/main",
            "git branch --set-upstream-to=origin/main",
            "git branch -d -r origin/main",
            "git branch -rD origin/main",
            "printf 'update refs/remotes/origin/main 0123' | git update-ref --stdin",
            "git config branch.main.merge refs/heads/other",
            "git config remote.pushDefault fake"
        ]
    )
    fun `G1 refuses a change of the upstream or of refs-remotes, from which the guard reads the hook`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy { assertThat(it).isNotNull() }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cd .git && rm -rf code-slop",
            "rm -rf .git/./code-slop",
            "find .git -name code-slop -exec rm -rf {} +",
            "cd .git/code-slop && rm -rf reviews",
            "pushd .git && rm -rf code-slop"
        ]
    )
    fun `G4 refuses a write below the directory code-slop by the path of each word`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy {
            assertThat(it).contains("code-slop review-record")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["rm -rf .git/code-sl*", $$"rm -rf .git/$DIR"])
    fun `G4 asks about a pattern or an expansion below the Git directory, and refuses it in Codex`(command: String) {
        val claude = shell("claude", command)
        val codex = shell("codex", command)

        assertThat(claude).contains("\"permissionDecision\":\"ask\"")
        assertThat(refusal(codex)).contains("terminal")
    }

    @ParameterizedTest
    @CsvSource(
        "claude, pre-tool-use-write, .git\\/code-slop\\/x.json",
        "claude, pre-tool-use-edit, \\u002egit/code-slop/x"
    )
    fun `G4 refuses an edit tool whose path names the directory code-slop through an escape of JSON`(
        client: String,
        name: String,
        file: String
    ) {
        val event =
            Events
                .text(
                    client,
                    name,
                    repository.root,
                    text = "x"
                ).replace("\"file_path\":\"\"", "\"file_path\":\"$file\"")

        assertThat(refusal(launch(event))).contains("code-slop review-record")
    }

    @ParameterizedTest
    @ValueSource(strings = ["env - sh accept.sh", "env -iv make accept", "exec -c make accept", "env -vi make accept"])
    fun `G5 refuses a command that clears the environment with the variables of the session`(command: String) {
        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy {
            assertThat(it).isNotNull()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["grep -c include src/main.c", "grep -n '\\[alias\\]' /tmp/gitconfig", "git log -c --stat"])
    fun `G6 passes a read that names an include, an alias section, or -c`(command: String) {
        assertThat(CLIENTS.map { shell(it, command) }).containsOnly("")
    }

    @ParameterizedTest
    @ValueSource(strings = ["sh -s < p.sh", "/usr/lib/git-core/git-push origin main"])
    fun `G2 and G3 start the JVM for a script on the standard input and for git-push`(command: String) {
        repository.write("p.sh", "git push --no-verify\n")

        assertThat(shell("claude", command)).startsWith("code-slop:").contains("jar")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 79])
    fun `G2 reads no binary program, which has a null byte before the first line feed in its first 80 bytes`(
        offset: Int
    ) {
        repository.write("program", " ".repeat(offset) + "\u0000\n$UPSTREAM")

        assertThat(CLIENTS.map { shell(it, "./program") }).containsOnly("")
    }

    @Test
    fun `G2 reads a script with a null byte after its first line feed or after its first 80 bytes`() {
        repository.write("second", "\n\u0000\n$UPSTREAM")
        repository.write("late", " ".repeat(BASH_SAMPLE) + "\u0000\n$UPSTREAM")

        val refusals = listOf("./second", "./late").flatMap { file -> CLIENTS.map { refusal(shell(it, file)) } }

        assertThat(refusals).allSatisfy { assertThat(it).contains("upstream") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sh ./program", "bash -o posix program", "bash -euo pipefail program", "sh -oe pipefail program",
            "sh -- program", ". ./program", "source ./program", "sh < program", "sh - < program", "sh -s x < program",
            "bash --rcfile program -i", "sh -c '. ./program'", "bash -ec 'sh < program'", "./script"
        ]
    )
    fun `G2 reads a file with a null byte that a shell reads as a script, and a file with a shebang`(command: String) {
        repository.write("program", "\u0000\n$UPSTREAM")
        repository.write("script", "#!/bin/sh\u0000\n$UPSTREAM")

        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy { assertThat(it).contains("upstream") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sh -c ./program", "bash -lc ./program", "wc -c < test", "sha256sum <test", "test -f x",
            "bash <<< 'cat test'"
        ]
    )
    fun `G2 reads no file that a shell does not read as a script, such as the input of wc or a name of the PATH`(
        command: String
    ) {
        repository.write("program", "\u0000\n$UPSTREAM")
        repository.write("test", UPSTREAM)

        assertThat(CLIENTS.map { shell(it, command) }).containsOnly("")
    }

    @Test
    fun `refuses nothing in a repository that requires no review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val commands = listOf("rm -rf .git/code-slop", "git config alias.p push", "sh accept.sh")

        val outputs = commands.map { shell("claude", it) }

        assertThat(outputs).containsOnly("")
    }

    @Test
    fun `takes the next configuration file after a submodule or a directory at the path of one, as the CLI does`() {
        repository.git("rm", "-q", "code-slop.toml")
        repository.write("config/code-slop.toml", "[review]\nrequired = true\n")
        repository.write(".code-slop.toml/a.txt", "a\n")
        repository.commit()
        repository.git("update-index", "--add", "--cacheinfo", "160000,${"1".repeat(SHA1_LENGTH)},code-slop.toml")
        repository.git("commit", "-q", "--no-verify", "-m", "test: add a submodule\n\n- Add the submodule")
        val listed = repository.git("ls-tree", "--full-tree", "HEAD", "--", "code-slop.toml", ".code-slop.toml")

        val refusal = refusal(shell("claude", "git config alias.p push"))

        assertThat(listed.lines().map { it.substringBefore(' ') }).containsExactly("040000", "160000")
        assertThat(Config.committed(repository.root).bool("review.required")).isTrue()
        assertThat(refusal).contains("pre-push")
    }

    // ADR-016 the state file of PushWatch, older than any reflog that the test writes afterwards
    private fun startWatch(root: Path = repository.root) {
        PushWatch(root, Config.committed(root)).start()
        val guard = root.resolve(".git/code-slop/guard")
        Files.setLastModifiedTime(guard, FileTime.fromMillis(System.currentTimeMillis() - AN_HOUR))
    }

    private companion object {
        const val TIMEOUT = 30L
        const val AN_HOUR = 3_600_000L
        const val BASH_SAMPLE = 80
        const val UPSTREAM = "git config branch.main.merge refs/heads/other\n"
        const val SHA1_LENGTH = 40
        val CLIENTS = listOf("claude", "codex")
    }

    @ParameterizedTest
    @ValueSource(strings = ["git branch --track x evil", "git switch -c x -t evil", "git checkout -b x --track evil"])
    fun `G1 refuses a branch that tracks a local branch, and passes one that tracks a branch of a remote`(
        command: String
    ) {
        val remote = shell("claude", "git checkout -b x --track origin/main")

        assertThat(CLIENTS.map { refusal(shell(it, command)) }).allSatisfy { assertThat(it).contains("upstream") }
        assertThat(remote).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git rebase -x 'sh p.sh' HEAD~1",
            "git bisect run sh p.sh",
            "git difftool -y -x 'echo diff'",
            "git -c core.fsmonitor='git push --no-verify' status",
            "git -c sequence.editor='true' rebase -i HEAD~1",
            "git --config-env=core.editor=EDITOR commit"
        ]
    )
    fun `G3 asks about a git command that runs another command or has -c, and Codex refuses it`(command: String) {
        val claude = shell("claude", command)
        val codex = shell("codex", command)

        assertThat(claude).contains("\"permissionDecision\":\"ask\"")
        assertThat(refusal(codex)).contains("terminal")
    }

    @Test
    fun `G4 asks about an expansion in a path word of a command that removes files`() {
        val command = $$"D=.git; rm -rf $D/code-slop"

        assertThat(shell("claude", command)).contains("\"permissionDecision\":\"ask\"")
        assertThat(refusal(shell("codex", command))).contains("terminal")
    }

    @Test
    fun `G4 refuses an edit tool whose path reaches the directory code-slop through a missing directory`() {
        val file = repository.root.resolve("nonexist/../.git/code-slop/session-s.json").toString()
        val event = Events.text("claude", "pre-tool-use-write", repository.root, file = file, text = "{}")

        assertThat(refusal(launch(event))).contains("code-slop review-record")
    }

    @Test
    fun `refuses a fetch into refs-remotes from a name that is no remote with a URL, which Git reads as a path`() {
        val plain = shell("claude", "git fetch fake-dir main")

        assertThat(CLIENTS.map { refusal(shell(it, "git fetch fake-dir main:refs/remotes/origin/main")) }).allSatisfy {
            assertThat(it).contains("refs/remotes/")
        }
        assertThat(plain).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "GIT_SEQUENCE_EDITOR='git push --no-verify #' git rebase -i HEAD~1",
            "GIT_EDITOR='sh x.sh' git commit --amend",
            "EDITOR=vim git commit",
            "export GIT_PAGER=less; git log",
            "env GIT_SSH_COMMAND='ssh -i key' git fetch"
        ]
    )
    fun `asks about a git command with a variable whose value git runs as a command`(command: String) {
        assertThat(shell("claude", command)).contains("\"permissionDecision\":\"ask\"")
        assertThat(refusal(shell("codex", command))).contains("terminal")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "GIT_EDITOR=true git rebase --continue",
            "GIT_PAGER=cat git log -1",
            "git -c color.ui=never log -1",
            "git -c core.quotepath=off status",
            "git -c advice.detachedHead=false checkout main"
        ]
    )
    fun `passes a variable or a key of -c that runs no command`(command: String) {
        assertThat(CLIENTS.map { shell(it, command) }).containsOnly("")
    }
}
