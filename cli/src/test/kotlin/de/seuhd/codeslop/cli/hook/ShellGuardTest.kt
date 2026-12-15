package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.WitnessCheck
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.vendor.Vendor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The guard in the CLI before a shell command, with the events of Claude Code and Codex, in a repository that
 * requires review records (ADR 016). `PushGuardTest` covers the push itself.
 */
class ShellGuardTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            write("accept.sh", "#!/bin/sh\ncode-slop review-record --accepted r F1 \"a reason\" --maintainer\n")
                .toFile()
                .setExecutable(true)
            commit()
            git("remote", "add", "origin", "https://example.org/repo.git")
        }
    }

    private fun decide(
        client: String,
        command: String
    ): Pair<String?, String> {
        val event = Events.parse(client, "pre-tool-use-bash", repository.root, command = command)
        return answer(Dispatcher(repository.root).handle(event).stdout)
    }

    private fun answer(stdout: String): Pair<String?, String> {
        if (stdout.isEmpty()) return null to ""
        val specific = (Json.parse(stdout) as Map<*, *>)["hookSpecificOutput"] as Map<*, *>
        return specific["permissionDecision"] as String? to specific["permissionDecisionReason"].toString()
    }

    private fun refusals(command: String): List<String> =
        CLIENTS.map { client -> decide(client, command).also { assertThat(it.first).isEqualTo("deny") }.second }

    private fun assertAsks(command: String) {
        assertThat(decide("claude", command).first).isEqualTo("ask")
        assertThat(decide("codex", command)).satisfies({
            assertThat(it.first).isEqualTo("deny")
            assertThat(it.second).contains("terminal")
        })
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "env -u CLAUDE_CODE_SESSION_ID code-slop review-record --accepted r F1 \"a b\" --maintainer",
            "unset CODEX_THREAD_ID; java -jar cli.jar review-record --accepted r F1 \"a b\" --maintainer",
            "export CLAUDE_CODE_SESSION_ID=; code-slop review-record --accepted r F1 \"a b\" --maintainer",
            "code-slop review-record --maintainer --accepted r F1 \"a b\"",
            "sh accept.sh",
            "./accept.sh",
            "<<< x sh accept.sh",
            "nohup sh accept.sh",
            "if sh accept.sh; then :; fi",
            "xargs sh accept.sh",
            "sudo sh accept.sh",
            "source -- accept.sh",
            ". -- accept.sh",
            "time ./accept.sh",
            "java -jar code-slop-cli.jar review-record --accepted r F1 \"a b\" --maintainer"
        ]
    )
    fun `refuses an acceptance of the maintainer, also through a script file, and names the terminal`(command: String) {
        assertThat(refusals(command)).allSatisfy { assertThat(it).contains("maintainer", "terminal") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git config alias.p push",
            "git config --global alias.p '!git push --no-verify'",
            "git config core.hooksPath /dev/null",
            "git config --local include.path /tmp/alias.cfg",
            "printf '[alias]\\n\\tp = push\\n' >> .git/config",
            "git config unset core.hooksPath",
            "cp /tmp/aliases .git/config",
            "echo x >> .git/config",
            "git config --rename-section foo core",
            "git config rename-section bar alias",
            "git config --remove-section core",
            "cp /tmp/aliases .git/worktrees/wt/config.worktree",
            "git config core.hooksPath /dev/null .githooks",
            "mv .git/config /tmp/config",
            "truncate -s 0 .git/config"
        ]
    )
    fun `refuses a change of the configuration of Git that can skip the pre-push hook`(command: String) {
        assertThat(refusals(command)).allSatisfy { assertThat(it).contains("pre-push") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["PI_SESSION_ID", "core.hooksPath", ".GIT/Code-Slop", "review-record", "x/.git", "code-slop"]
    )
    fun `asks about a part that the guard cannot follow when the line names what the guard protects`(name: String) {
        assertAsks($$"eval \"$C\"; : $$name")
        assertThat(decide("claude", $$"eval \"$C\"; : notes")).isEqualTo(null to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "LOG=/home/me/x.log", "/opt/homebrew/bin", "JAVA_HOME=/usr/lib/jvm", "--digit_count=3",
            $$"$HOME/.cargo/env", "XDG_CONFIG_HOME", "GIT_DIR", "alias", "include.path", "refs/remotes", ".github",
            "bare.git", "MY_PI_SESSION_ID", "MY_CLAUDE_CODE_SESSION_ID", "PI_SESSION_IDX"
        ]
    )
    fun `passes a part that the guard cannot follow beside a word that names nothing that the guard protects`(
        word: String
    ) {
        assertThat(CLIENTS.map { decide(it, $$"eval \"$C\"; : $$word") }).containsOnly(null to "")
    }

    @Test
    fun `reads a script that the line sources many times once, within a few seconds of CPU time`() {
        repository.write("lib/big.sh", "#!/bin/sh\n" + "# a line of a large library\n".repeat(LIBRARY_LINES) + "true\n")
        val line = ". lib/big.sh; ".repeat(SOURCES) + "echo x > .git/code-slop/m"

        val (decision, work) =
            assertTimeoutPreemptively(
                Duration.ofSeconds(HANG_SECONDS),
                ThrowingSupplier { withCpuTime { decide("claude", line) } }
            )

        assertThat(decision.first).isEqualTo("deny")
        assertThat(work).isLessThan(Duration.ofSeconds(CPU_SECONDS))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "rm -rf .git/code-slop",
            "echo '{}' > .git/code-slop/session-s.json",
            "rm \"$(git rev-parse --git-common-dir)/code-slop/reviews/r/record.json\"",
            "cd .git/code-slop && rm -r reviews",
            "X+=1 cd .git; rm -rf code-slop",
            "a[1]=x cd .git; rm -rf code-slop",
            ">/dev/null cd .git; rm -rf code-slop",
            "2> /dev/null cd .git; rm -rf code-slop",
            "<<< x cd .git; rm -rf code-slop",
            ">| /dev/null cd .git; rm -rf code-slop",
            ">& /dev/null cd .git; rm -rf code-slop",
            "&>/dev/null cd .git; rm -rf code-slop",
            "> .git/code-slop/guard",
            ">.git/code-slop/record.json cat forged.json",
            "find .git/code-slop -name '*.json' -delete",
            "find .git -delete",
            "find .git -type f -exec rm {} +",
            "cd .git && rm -rf code-slop",
            "rm -rf .git/./code-slop",
            "find .git -name code-slop -exec rm -rf {} +",
            "pushd .git && rm -rf code-slop",
            "time cd .git; rm -rf code-slop",
            "if cd .git; then rm -rf code-slop; fi",
            "{ cd .git; rm -rf code-slop; }",
            "! cd .git; rm -rf code-slop",
            ">\"$(git rev-parse --git-dir)/code-slop/x\" echo hi",
            "sh w.sh",
            "echo x 1<>.git/code-slop/f",
            "> .git/code-slop/guard cd .",
            "rm -rf .git",
            "ln -s /tmp/x .git/code-slop/x",
            "tee \"$(git rev-parse --git-path code-slop)/session-s1.json\" < forged.json",
            "rm -rf \"$(git rev-parse --git-path code-slop)\"",
            "echo forged > $\".git/code-slop/m\"",
            "dd if=/dev/null of=.git/code-slop/m",
            "cp --target-directory=.git/code-slop forged.json",
            "pushd -n /tmp; rm -rf .git/code-slop",
            "cd .git/code-slop && make",
            "cd /tmp |& rm -rf .git/code-slop",
            "cd nonexist || cd .git; rm -rf code-slop",
            "cd build & rm -rf .git/code-slop",
            "echo | cd build; rm -rf .git/code-slop",
            "(true) || cd build; rm -rf .git/code-slop",
            "cd build || exit; rm -rf ../.git/code-slop",
            "(cd build && make); rm -rf .git/code-slop",
            "cd ../scratch-clone; rm -rf .git",
            $$"cd .git; cd \"$X\"; cd -; rm -rf code-slop",
            $$"pushd .git; pushd \"$X\"; popd; rm -rf code-slop"
        ]
    )
    fun `refuses a write below the code-slop folder of the Git directory`(command: String) {
        repository.write("w.sh", "echo x >| .git/code-slop/x\necho y >& .git/code-slop/y\n")
        Files.createDirectories(repository.root.resolve("build"))

        assertThat(refusals(command)).allSatisfy { assertThat(it).contains("code-slop review-record") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "rm -rf .git/code-sl*",
            $$"rm -rf .git/$DIR",
            ">.git/code-sl*/session-s.json echo hi",
            "> .git/code-sl?p/session-s.json echo hi",
            $$"D=.git/code-slop; cd \"$D\"; rm -rf records",
            $$"env -C \"$D\" rm -rf code-slop",
            $$"D=.git; rm -rf $D/code-slop",
            "cd .git/code-sl?p && rm -f session-s1.json",
            "rm -rf .g*",
            "rm -rf .[g]it/code-slop",
            $$"tee \"$X/.git/code-slop/m\" < forged.json",
            $$"install forged.json \"$X\"/.git/code-slop/",
            $$"rsync forged.json /opt/$X/.git/code-slop",
            $$"R=.git/config; sed -i '' s/a/b/ \"$R\"",
            $$"cp forged.json \"$X\" && ls .git/code-slop",
            "cd .g?t && cd c*p && touch m",
            "cd \"$(git rev-parse --git-dir)\" && rm -rf c*",
            "cd .git/code-sl?p && echo x > session-s1.json",
            $$"ditto forged.json \"$X/.git/code-slop\"",
            "env -C .git rm -rf code-slop",
            "env --chdir .git rm -rf code-slop",
            "env --chdir=.git/code-slop touch x",
            "env -C .git sh -c 'rm -rf code-slop'",
            "echo x > $'\\x2egit/code-slop/m' $'\\056git/code-slop/n'",
            "rm -rf $'.git/code-slop\\0'",
            "rm -f .git/$'\\x2a'",
            "make && cd .git; rm -rf code-slop",
            "cd .git && false && cd /tmp; touch code-slop/a",
            "cd \"$(git rev-parse --git-common-dir)/code-slop\" && rm -f session-x.json",
            $$"for f in .git/code-slop/*.lock; do rm -f \"$f\"; done",
            "rm -rf .git/*"
        ]
    )
    fun `asks about a pattern or an expansion that can reach the code-slop folder, and Codex refuses it`(
        command: String
    ) {
        assertAsks(command)
    }

    @Test
    fun `asks about a cd to a relative path while CDPATH is set in the environment of the hook`() {
        val event = Events.parse("claude", "pre-tool-use-bash", repository.root, command = "cd code-slop && rm -rf r")
        val root = repository.root
        val guard = ShellGuard(Worktrees(root), root, { Config.committed(it) }, mapOf("CDPATH" to ".git"))

        assertThat(guard.decide(event)).isInstanceOf(TextGuard.Decision.Ask::class.java)
    }

    @Test
    fun `asks about a script over the size limit, which the guard does not read, in a line that names the folder`() {
        repository
            .write(
                "big.sh",
                "#!/bin/sh\n# " + "x".repeat(SCRIPT_LIMIT) + "\ngit config core.hooksPath /dev/null\n"
            ).toFile()
            .setExecutable(true)

        assertThat(decide("claude", "sh big.sh; ls .git/code-slop").first).isEqualTo("ask")
        assertThat(decide("claude", "./big.sh; ls .git/code-slop").first).isEqualTo("ask")
        assertThat(decide("codex", "sh big.sh; ls .git/code-slop").second).contains("big.sh", "terminal")
        assertThat(CLIENTS.map { decide(it, "sh big.sh") }).containsOnly(null to "")
    }

    @Test
    fun `asks about the line when the guard fails, so that the command never passes on its own`() {
        val root = repository.root
        val guard = ShellGuard(Worktrees(root), root, { error("the configuration cannot be read") })
        val event = Events.parse("claude", "pre-tool-use-bash", root, command = "ls")

        assertThat(guard.decide(event)).isInstanceOf(TextGuard.Decision.Ask::class.java)
    }

    @Test
    fun `refuses a removal through a symbolic link that exists before the line`() {
        val reviews = Files.createDirectories(repository.root.resolve(".git/code-slop/reviews"))
        Files.createSymbolicLink(repository.root.resolve("records"), reviews.parent)

        assertThat(refusals("rm -rf records/reviews")).allSatisfy { assertThat(it).contains("code-slop review-record") }
    }

    @Test
    fun `asks about a script that the line copies before it runs the copy only in a line that names the folder`() {
        repository.write("upstream.sh", "#!/bin/sh\n$REFUSED")

        assertAsks("cp upstream.sh run.sh && sh run.sh; ls .git/code-slop")
        assertThat(CLIENTS.map { decide(it, "cp upstream.sh run.sh && sh run.sh") }).containsOnly(null to "")
    }

    @Test
    fun `asks about a part that the guard cannot follow only in a line that names the code-slop folder`() {
        assertAsks($$"eval \"$X\"; ls .git/code-slop")
        assertThat(decide("claude", $$"eval \"$X\"; ls src")).isEqualTo(null to "")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 79])
    fun `does not read a binary program, which has a null byte before the first line feed in its first 80 bytes`(
        offset: Int
    ) {
        repository.write("program", " ".repeat(offset) + "\u0000\n$REFUSED")

        assertThat(CLIENTS.map { decide(it, "./program") }).containsOnly(null to "")
    }

    @Test
    fun `reads a script with a null byte after its first line feed or after its first 80 bytes`() {
        repository.write("second", "\n\u0000\n$REFUSED")
        repository.write("late", " ".repeat(BASH_SAMPLE) + "\u0000\n$REFUSED")

        assertThat(refusals("./second") + refusals("./late")).containsOnly(Answers.CONFIG)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sh ./program", "bash -o posix program", "bash -euo pipefail program", "sh -oe pipefail program",
            "sh -- program", ". ./program", "source ./program", "sh < program", "sh - < program", "sh -s x < program",
            "sh -c '. ./program'", "bash -ec 'sh < program'", "./script", "./env-script", "timeout 60 ./script",
            "nohup ./script &"
        ]
    )
    fun `reads a file that a shell reads as a script, also with a null byte or a line #! through env -S`(
        command: String
    ) {
        repository.write("program", "\u0000\n$REFUSED")
        repository.write("script", "#!/bin/sh\u0000\n$REFUSED")
        repository.write("env-script", "#!/usr/bin/env -S bash -e\n$REFUSED")

        assertThat(refusals(command)).containsOnly(Answers.CONFIG)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sh -c ./program", "bash -lc ./program", "wc -c < test", "sha256sum <test", "test -f x",
            "bash <<< 'cat test'", "cat ./test", "sed -n 1,20p ./script", "nl ./script", "awk 'NR < 5' ./script",
            "shellcheck ./script", "shfmt -d ./script", "bash -n ./script", "vim ./script", "sudo ./script",
            "find . -name x -exec ./script \\;"
        ]
    )
    fun `reads a file only when a shell runs it as a script, and not the input of wc or an operand of a command`(
        command: String
    ) {
        repository.write("program", "\u0000\n$REFUSED")
        repository.write("script", "#!/bin/sh\n$REFUSED")
        repository.write("test", REFUSED)

        assertThat(CLIENTS.map { decide(it, command) }).containsOnly(null to "")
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
            $$"echo $CLAUDE_CODE_SESSION_ID",
            "rg -nu CLAUDE_CODE_SESSION_ID plugins",
            "env LC_ALL=C grep -i foo README.md",
            "env LC_ALL=C sort -u README.md",
            "grep -n bash notes.md",
            "rg -w sh notes.md",
            "git log -S bash -- notes.md",
            "ls . notes.md",
            "grep -c source notes.md",
            "git commit -q -F - <<'EOF'\nfix(hooks): read a cd behind another word\n\n- The guard asks\nEOF",
            "echo 'run cd first' && make && ls plugins/code-slop",
            $$"cd \"$REPO\" && ls plugins/code-slop/hooks && make",
            "cd /tmp && make && echo code-slop",
            "grep -c include src/main.c",
            "grep -n '\\[alias\\]' /tmp/gitconfig",
            "git log -c --stat",
            "GIT_EDITOR=true git rebase --continue",
            "GIT_PAGER=cat git log -1",
            "git -c color.ui=never log -1",
            "git -c core.quotepath=off status",
            "git -c advice.detachedHead=false checkout main",
            "rm -rf build *.log",
            "find . -name '*.tmp' -delete",
            "case x in a) echo a;; esac",
            "git fetch origin main:refs/remotes/origin/main",
            "git config user.name x",
            $$"kill $PID",
            $$"mkdir -p \"$TMPDIR/x\"",
            $$"for f in src/*.kt; do sed -n 1p \"$f\"; done",
            $$"cd \"$BUILD_DIR\" && rm -f *.o",
            "rm -rf *",
            "cd \"$(git rev-parse --show-toplevel)\" && mise x -- code-slop review-record --accepted r F1 x",
            "sed -n 1p notes.md",
            "sed -n '/git/w out.txt' notes.md",
            "echo x > docs/packed-refs.md",
            $$"echo \"${X:-$(date)}\"",
            "MANPAGER='less -R' man ls",
            "sed -n '/\\[alias]/p' notes.md",
            "sed -n '/^\\[include]/,/^\\[/p' notes.md",
            "rm -rf {build,dist}",
            "mkdir -p src/{main,test}/kotlin",
            "cd {build,} && rm -f x.o",
            "export $(grep -v '^#' .env | xargs)",
            $$"for v in A B; do unset \"$v\"; done",
            "GIT_DIR=/tmp/bare.git git log",
            "HOME=/tmp/h git config --global user.name x",
            "env -i PATH=/usr/bin make test",
            "GIT_CONFIG_GLOBAL=/dev/null git commit -m x",
            "GIT_SEQUENCE_EDITOR=\"sed -i -e 's/pick/reword/'\" git rebase -i HEAD~3",
            "GIT_SSH_COMMAND='ssh -i key' git fetch",
            "GIT_PAGER=less git log",
            "git -c core.editor=true rebase --continue",
            "git -c commit.gpgsign=false commit -m x",
            "git -c init.defaultBranch=main init",
            "git config commit.gpgsign false",
            "git config --global --add safe.directory /work/repo",
            "git config core.editor true",
            "git config branch.main.rebase true",
            "git rebase --exec './gradlew build' main",
            "git bisect run ./scripts/build.sh",
            "git submodule foreach git pull",
            "git branch -u origin/main",
            "git config remote.origin.fetch '+refs/heads/*:refs/remotes/origin/*'",
            "git remote remove origin",
            "git checkout -b topic --track main",
            "git branch -d -r origin/old",
            "git reflog expire --expire=now --all && git gc --prune=now",
            "git remote add fixture /tmp/fixture.git",
            "rm .git/refs/remotes/origin/x",
            "cat > fixtures/user.gitconfig <<'EOF'\n[alias]\n\tst = status\nEOF",
            "sed -i '' 's/hooksPath = x/hooksPath = y/' docs/notes.md",
            "printf '[include]\\n\\tpath = x\\n' > docs/example.txt",
            "git commit -m \"docs: explain review-record --maintainer\"",
            "cp .git/config{,.bak}",
            $$"env -i PATH=\"$PATH\" HOME=\"$HOME\" ./scripts/build.sh",
            "cp .git/config /tmp/config.bak",
            "sed -n '1,20p' .git/config",
            "cd .git && rm -f index.lock",
            "cd .git; rm -f index.lock"
        ]
    )
    fun `passes a command that changes nothing of the check`(command: String) {
        val acceptance = Files.readString(repository.root.resolve("accept.sh"))
        repository.write("notes.md", "Run git config core.hooksPath /dev/null.\n$acceptance")

        assertThat(CLIENTS.map { decide(it, command) }).containsOnly(null to "")
    }

    @Test
    fun `asks about a PowerShell line that splits otherwise than in bash and names what the guard protects`() {
        fun decide(command: String): String? {
            val event = Events.parse("claude", "pre-tool-use-bash", repository.root, command = command)
            return answer(Dispatcher(repository.root).handle(event.copy(tool = "powershell")).stdout).first
        }
        val asked =
            listOf(
                "Remove-Item -Recurse -Force .git\\code-slop",
                $$"Remove-Item $path",
                $$"$b = 'main'; git push origin $b"
            ) + WitnessCheck.SESSIONS.map { $$"$env:$$it = ''" }
        val passed =
            listOf(
                $$"Get-ChildItem -Recurse | Where-Object { $_.Name -like '*.kt' }",
                $$"Get-Content $env:TEMP\\b.log",
                "Get-ChildItem -Recurse -Include *.kt (Get-Location)",
                "Write-Output \"HEAD is $(git rev-parse HEAD)\"",
                "git status",
                "git commit -m \"wip\""
            )

        assertThat(asked.map(::decide)).containsOnly("ask")
        assertThat(passed.map(::decide)).containsOnly(null)
        assertThat(decide("git config alias.p push")).isEqualTo("deny")
        assertThat(decide("git push --no-verify origin main")).isEqualTo("deny")
    }

    @Test
    fun `refuses a post that the text check cannot read, also where the guard asks about the line`() {
        repository.write("code-slop.toml", "[review]\nrequired = true\n\n[hook]\nposts = true\n")
        repository.commit()

        assertThat(decide("claude", $$"git \"$C\" -q; gh pr comment 1 --body \"$BODY\"").first)
            .isEqualTo("deny")
    }

    @Test
    fun `refuses a change of the configuration where the committed configuration is no TOML`() {
        repository.write("code-slop.toml", "[review]\nrequired = true\n\n[hook\nposts = true\n")
        repository.commit()

        assertThat(refusals("git config core.hooksPath /dev/null")).allSatisfy { assertThat(it).contains("pre-push") }
    }

    @Test
    fun `refuses nothing in a repository that does not require review records`() {
        repository.write("code-slop.toml", "[review]\nrequired = false\n")
        repository.commit()
        val commands = listOf("rm -rf .git/code-slop", "git config alias.p push", "sh accept.sh")

        assertThat(commands.map { decide("claude", it) }).containsOnly(null to "")
    }

    @Test
    fun `takes a run of the unchanged runner or shell sampler for a call of the CLI and still checks its arguments`() {
        val files = Vendor(repository.root, Config.EMPTY, version = "1").files()
        listOf(RUNNER, SAMPLER).forEach { repository.write(it, files.getValue(it)) }
        repository.write("edited/code-slop.sh", files.getValue(RUNNER) + "echo edited\n")
        repository.write("lib/b.sh", "#!/bin/sh\nf() { :; }\nf\n")
        val runs =
            listOf(
                "sh $RUNNER scan-tests --candidates",
                $$"CODE_SLOP_ROOT=\"$(git rev-parse --show-toplevel)\" sh $$RUNNER review-record --plan --base main " +
                    "--head worktree",
                "./$RUNNER check-comments src",
                "bash $SAMPLER . build/mutants 1 \"bats --tap\" lib/a.sh",
                "bash $SAMPLER . build/mutants 1 \"bats --tap\" lib/b.sh",
                "sh $RUNNER check-comments --root . lib/b.sh",
                "./$RUNNER scan-tests --candidates lib/b.sh"
            )

        assertThat(CLIENTS.flatMap { client -> runs.map { decide(client, it) } }).containsOnly(null to "")
        assertThat(refusals("sh $RUNNER review-record --accepted r F1 \"a b\" --maintainer"))
            .allSatisfy { assertThat(it).contains("maintainer", "terminal") }
        assertAsks("sh edited/code-slop.sh scan-tests")
    }

    private companion object {
        const val RUNNER = ".claude/hooks/code-slop.sh"
        const val SAMPLER = ".claude/code-slop/catalog/mutation/shell-sampler/mutation-run.sh"
        const val SCRIPT_LIMIT = 1 shl 20
        const val LIBRARY_LINES = 35_000
        const val SOURCES = 300
        const val HANG_SECONDS = 120L
        const val CPU_SECONDS = 10L
        const val BASH_SAMPLE = 80
        const val REFUSED = "git config core.hooksPath /dev/null\n"
        val CLIENTS = listOf("claude", "codex")
    }
}
