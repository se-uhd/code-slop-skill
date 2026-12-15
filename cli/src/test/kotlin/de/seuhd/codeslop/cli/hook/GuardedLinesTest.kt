package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * The guard before a shell command in a repository that requires review records (ADR 016). It follows the directory
 * through a line to read a script and to place a path, also after a `cd` that fails. It reads the list of a loop as
 * the values of its variable, and it passes a write to an expansion in a line that names no path that it protects.
 * `ShellGuardTest` covers the other forms.
 */
class GuardedLinesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            commit()
        }
    }

    // ADR-016 the decision and the reason of the guard for the command under each client, with a null decision when
    // the command runs
    private fun answers(command: String): List<Pair<String?, String>> =
        listOf("claude", "codex").map { client ->
            val event = Events.parse(client, "pre-tool-use-bash", repository.root, command = command)
            val stdout = Dispatcher(repository.root).handle(event).stdout
            val specific = (Json.parse(stdout.ifEmpty { "{}" }) as Map<*, *>)["hookSpecificOutput"] as? Map<*, *>
            val reason = specific?.get("permissionDecisionReason")?.toString().orEmpty()
            specific?.get("permissionDecision") as String? to reason
        }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"rm -f \"$tmp\"",
            $$"echo x > \"$out\"",
            $$"cp a \"$out\"/",
            $$"for f in *.txt; do mv \"$f\" \"${f%.txt}.md\"; done",
            $$"for f in src/*.kt; do cp \"$f\" build/; done",
            $$"git -C \"$root\" diff --binary HEAD >\"$scratch/change.diff\"",
            $$"tee /opt/$X < forged.json",
            $$"install forged.json /opt/$X",
            $$"rsync forged.json /opt/$X",
            $$"sed -i '' s/a/b/ \"$R\"",
            $$"ditto forged.json /opt/$X"
        ]
    )
    fun `passes a write to an expansion in a line that names no path that the guard protects`(command: String) {
        assertThat(answers(command)).containsOnly(null to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cd build && make",
            "cd build; ls",
            "cd build && git init -q && rm -rf .git",
            "cd frontend 2>/dev/null || cd build; ls",
            "mkdir -p out/x && cd out/x && touch a",
            "cd build && npm run dev & sleep 0; npm test",
            $$"for d in build frontend; do (cd \"$d\" && ls); done",
            "if [ -d .git ]; then (cd build && make); fi",
            "pushd build && make && popd",
            "cd \"$(git rev-parse --show-toplevel)\" && ls",
            "cd build; find . -name '*.json' -delete",
            $$"cd \"$CLAUDE_PROJECT_DIR\" && rm -rf node_modules",
            "cd missing || cd build && make",
            "rm -rf out; cd build; ls",
            "cd build || exit 1; rm -rf out",
            "sed -i.bak 's/git push --no-verify/git push/' docs/a.md",
            "sed -i.bak 's/rm -rf .git\\/code-slop/rm -rf build/' docs/a.md",
            "ssh host 'git push --no-verify origin main'",
            "npm test -- --grep \"rm -rf .git/code-slop\"",
            "watch -n 5 'git status'",
            "script -q -c 'make test' /dev/null",
            "docker run --rm img sh -c 'git log -1'",
            $$"source \"$HOME/.cargo/env\" && cargo test",
            $$". \"$HOME/.nvm/nvm.sh\" && npm test",
            $$"source \"$NVM_DIR/nvm.sh\" && npm test",
            "sed -n '1,20p' .git/config",
            "less ~/.gitconfig",
            "cp .git/config /tmp/config.bak",
            "cp .git/config{,.bak}",
            "awk '/url/' .git/config",
            "sort .git/config",
            "tree .git",
            "od -c .git/config",
            "rm -f .git/*.lock",
            "rm -f .git/refs/heads/*.lock",
            "python3 -c \"print('git push')\"",
            "make push",
            "bash -n accept.sh",
            "sed -n 1,20p accept.sh"
        ]
    )
    fun `passes an ordinary line of the work of an agent, such as a cd, a read of a script, or a sed edit`(
        command: String
    ) {
        repository.write("accept.sh", "#!/bin/sh\ncode-slop review-record --accepted r F1 x --maintainer\n")
        repository.write("docs/a.md", "Never run git push --no-verify.\n")
        Files.createDirectories(repository.root.resolve("build"))

        assertThat(answers(command)).containsOnly(null to "")
    }

    @Test
    fun `runs one shard of the PIT job script of this repository without a question`() {
        val script = Path.of(System.getProperty("user.dir")).parent.resolve("scripts/pit-job.sh")
        repository.write("scripts/pit-job.sh", Files.readString(script)).toFile().setExecutable(true)

        assertThat(answers("PIT_SHARD=1/4 scripts/pit-job.sh")).containsOnly(null to "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git status && cd scripts && sh upstream.sh",
            "npm ci && cd scripts && (sh upstream.sh)",
            "cd \"$(git rev-parse --show-toplevel)\" && sh scripts/upstream.sh",
            "cd scripts && cd \"$(git rev-parse --show-toplevel)\" && sh scripts/upstream.sh"
        ]
    )
    fun `reads a script after a cd that && joins after another command or after a cd to the worktree of git`(
        command: String
    ) {
        repository.write("scripts/upstream.sh", "#!/bin/sh\ngit config core.hooksPath /dev/null\n")

        assertThat(answers(command)).allSatisfy { (decision, reason) ->
            assertThat(decision).isEqualTo("deny")
            assertThat(reason).contains(Answers.CONFIG)
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cd /nonexistent; rm -rf .git/code-slop",
            "cd ../scratch-clone; rm -rf .git",
            "cd build 2>/dev/null || mkdir build; rm -rf .git/code-slop",
            "cd code-slop.toml; rm -rf .git/code-slop",
            "(cd /nonexistent; rm -rf .git/code-slop)",
            "cd /nonexistent\nrm -rf .git/code-slop",
            "pushd /nonexistent; rm -rf .git/code-slop; popd",
            "cd /nonexistent && true; cp /dev/null .git/config",
            "make && cd /nonexistent && true; cp /dev/null .git/config"
        ]
    )
    fun `refuses a write to a guarded path after a cd or pushd to a path that is not a directory`(command: String) {
        assertThat(answers(command)).allSatisfy { (decision, _) -> assertThat(decision).isEqualTo("deny") }
    }

    @Test
    fun `asks about a find after a cd to a path that is not a directory, as without the cd`() {
        val folder = Files.createDirectories(repository.root.resolve(".git/code-slop"))
        Files.writeString(folder.resolve("marker.json"), "{}\n")
        val find = "find . -name '*.json' -delete"

        val asked = answers("cd build/tmp; $find")

        assertThat(asked.map { it.first }).containsExactly("ask", "deny")
        assertThat(asked).isEqualTo(answers(find))
    }

    @ParameterizedTest
    @ValueSource(strings = ["cd build && rm -rf .git", "mkdir -p out/x && cd out/x && rm -rf .git"])
    fun `passes a removal of the Git directory of a directory that the line enters with &&`(command: String) {
        assertThat(answers(command)).containsOnly(null to "")
    }

    @Test
    fun `refuses a removal of the Git directory after a cd and a semicolon to a directory that the line creates`() {
        assertThat(answers("mkdir -p out/x; cd out/x; rm -rf .git")).allSatisfy { (decision, _) ->
            assertThat(decision).isEqualTo("deny")
        }
    }

    @Test
    fun `asks before a write to an expansion in a line that names a guarded file relative to an unknown directory`() {
        val asked = answers($$"cd \"$X\" && cp /tmp/new \"$T\" && cat .git/config")

        assertThat(asked.map { it.first }).containsExactly("ask", "deny")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"for f in .git/code-slop/*.json; do rm -f \"$f\"; done",
            $$"for f in .git/code-slop/*.lock; do rm -f \"$f\"; done",
            $$"for d in .git/code-slop/reviews/*/; do rm -rf \"$d\"; done",
            $$"select f in .git/code-slop/x; do rm -f \"$f\"; break; done",
            $$"for x in a .git/config; do cp /dev/null \"$x\"; done"
        ]
    )
    fun `asks about a loop that writes or removes a path of its list that the guard protects`(command: String) {
        assertThat(answers(command).map { it.first }).containsExactly("ask", "deny")
    }

    @Test
    fun `refuses review-record with --maintainer from the list of a loop`() {
        val loop = $$"for o in --maintainer; do code-slop review-record --accepted r F1 \"a b\" \"$o\"; done"

        assertThat(answers(loop)).allSatisfy { (decision, reason) ->
            assertThat(decision).isEqualTo("deny")
            assertThat(reason).contains(Answers.MAINTAINER)
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"for f in a b c; do echo \"$f\"; done",
            $$"for f in build/*.json; do rm -f \"$f\"; done",
            $$"for f in \"$tmp\"/*.json; do rm -f \"$f\"; done",
            $$"for f; do rm -f \"$f\"; done",
            $$"select f in *.md; do cp \"$f\" docs/; break; done"
        ]
    )
    fun `runs an ordinary loop over its list without a question`(command: String) {
        assertThat(answers(command)).containsOnly(null to "")
    }
}
