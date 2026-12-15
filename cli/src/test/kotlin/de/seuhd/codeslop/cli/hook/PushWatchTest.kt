package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The check of what the guard could not see (ADR 016), with the events of Claude Code and Codex. After each shell
 * command and at the end of a turn, it reports a change of the push hooks and a push without a review record.
 */
class PushWatchTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { fixture(work, "[review]\nrequired = true\n") }

    private fun fixture(
        dir: Path,
        config: String
    ): Reviews =
        Reviews(dir, config).apply {
            repository.write(".githooks/pre-push", "#!/bin/sh\nexit 0\n").toFile().setExecutable(true)
            repository.commit("chore: add the hook\n\n- Add the hook pre-push")
            repository.git("config", "core.hooksPath", ".githooks")
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
        }

    // ADR-016 the project is the worktree that holds the launcher of the session, which can differ from cwd
    private fun handle(
        client: String,
        name: String,
        command: String = "ls",
        cwd: Path = reviews.root,
        project: Path = reviews.root
    ): Map<*, *> {
        val stdout = Dispatcher(project).handle(Events.parse(client, name, cwd, command = command)).stdout
        return if (stdout.isEmpty()) emptyMap<String, Any>() else Json.parse(stdout) as Map<*, *>
    }

    private fun shell(client: String): Map<*, *> = handle(client, "post-tool-use-bash")

    private fun push(vararg args: String) = reviews.repository.git("push", "-q", "--no-verify", *args)

    // ADR-016 the branch and the remote-tracking ref turn the records off, so that the guard no longer applies
    private fun pause() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews\n\n- Pause the reviews")
        reviews.repository.git("update-ref", "refs/remotes/origin/main", "HEAD")
    }

    private fun worktree(name: String): Path {
        val dir = work.resolve(name)
        reviews.repository.git("worktree", "add", "-q", "-b", name, dir.toString())
        return dir.toRealPath()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `names a change of the hooks after a shell command once, to the user and to the agent`(client: String) {
        handle(client, "user-prompt-submit")
        val quiet = shell(client)
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val changed = shell(client)
        val again = shell(client)

        assertThat(quiet).isEmpty()
        assertThat(changed["systemMessage"].toString()).contains("/tmp/elsewhere", "hooks")
        assertThat((changed["hookSpecificOutput"] as Map<*, *>)["additionalContext"].toString()).contains("hooks")
        assertThat(again).isEmpty()
    }

    @Test
    fun `keeps one state of the hooks for each worktree, so that the sessions in two worktrees do not get a note`() {
        val side = worktree("side")
        handle("claude", "user-prompt-submit")
        handle("codex", "user-prompt-submit", cwd = side, project = side)

        val main = shell("claude")
        val linked = handle("codex", "post-tool-use-bash", cwd = side, project = side)
        val mainAgain = shell("claude")

        assertThat(listOf(main, linked, mainAgain)).containsOnly(emptyMap<String, Any>())
    }

    @Test
    fun `names a change of the hooks in the linked worktree of the working directory of the event`() {
        val side = worktree("side")
        handle("claude", "user-prompt-submit")
        side.resolve(".githooks/pre-push").toFile().setExecutable(false)

        val after = handle("claude", "post-tool-use-bash", "chmod -x .githooks/pre-push", side)

        assertThat(after["systemMessage"].toString()).contains("$side/.githooks", "pre-push")
    }

    @Test
    fun `names a change of the hooks at the end of a turn and one between two turns`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")
        val stop = handle("claude", "stop")
        reviews.repository.git("config", "core.hooksPath", ".githooks")
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "--unset", "core.hooksPath")

        handle("codex", "user-prompt-submit")
        val next = shell("codex")
        val again = shell("codex")

        assertThat(stop["systemMessage"].toString()).contains("/tmp/elsewhere")
        assertThat(next["systemMessage"].toString()).contains(reviews.root.resolve(".git/hooks").toString())
        assertThat(again).isEmpty()
    }

    @Test
    fun `keeps the text of a change between two turns, also with a backslash or a line break in a path`() {
        val odd = work.toRealPath().resolve("odd\\\t\r\nhooks").toString()
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", odd)
        handle("codex", "user-prompt-submit")

        val next = shell("codex")

        assertThat(next["systemMessage"].toString()).contains(odd)
    }

    @Test
    fun `names the hooks before a change, also with a backslash or a line break in their path`() {
        val odd = work.toRealPath().resolve("odd\\\t\r\nhooks").toString()
        reviews.repository.git("config", "core.hooksPath", odd)
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val next = shell("claude")

        assertThat(next["systemMessage"].toString()).contains("from $odd|")
    }

    @Test
    fun `names a change of the hooks in a worktree whose path has a tab`() {
        val tabbed = fixture(work.resolve("tab\tbed"), "[review]\nrequired = true\n")
        val watch = PushWatch(tabbed.root, Config.committed(tabbed.root)) { true }
        watch.start()
        tabbed.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val notes = watch.notes()

        assertThat(notes).anySatisfy { assertThat(it).contains("/tmp/elsewhere") }
    }

    @Test
    fun `does not name a change of the hooks where neither the branch nor a remote requires records, after a check`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews\n\n- Pause the reviews")
        reviews.repository.git("update-ref", "refs/remotes/origin/main", "HEAD")
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val after = shell("claude")

        assertThat(after).isEmpty()
    }

    @Test
    fun `does not name a change of the hooks from a turn without the guard when a later turn requires records`() {
        handle("claude", "user-prompt-submit")
        pause()
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")
        handle("claude", "user-prompt-submit")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = true\n")
        reviews.repository.commit("chore: require reviews\n\n- Require the reviews")
        reviews.repository.git("update-ref", "refs/remotes/origin/main", "HEAD")

        handle("claude", "user-prompt-submit")
        val after = shell("claude")

        assertThat(after).isEmpty()
    }

    @Test
    fun `does not name a change of the hooks from the start of a turn once the guard no longer applies`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")
        handle("claude", "user-prompt-submit")
        pause()
        handle("claude", "user-prompt-submit")

        val stop = handle("claude", "stop")

        assertThat(stop).isEmpty()
    }

    @Test
    fun `names a change of the hooks on a branch that pauses the records while the default branch requires them`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("checkout", "-q", "-b", "paused")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews\n\n- Pause the reviews")
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val after = shell("claude")

        assertThat(after["systemMessage"].toString()).contains("/tmp/elsewhere", "hooks")
    }

    @Test
    fun `names a change of the hooks of a root that Git lists under another path, such as a symbolic link`() {
        val link = Files.createSymbolicLink(work.resolve("link"), reviews.root)
        val watch = PushWatch(link, Config.committed(link)) { true }
        watch.start()
        reviews.repository.git("config", "core.hooksPath", "/tmp/elsewhere")

        val notes = watch.notes()

        assertThat(notes).anySatisfy { assertThat(it).contains(link.toString(), "/tmp/elsewhere") }
    }

    @Test
    fun `does not name a change after which Git runs the vendored hook, as the postinstall of mise sets it`() {
        reviews.repository.git("config", "--unset", "core.hooksPath")
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", ".githooks")

        val after = handle("claude", "post-tool-use-bash", "git config core.hooksPath .githooks")

        assertThat(after).isEmpty()
    }

    @Test
    fun `names the changes of the hooks of the consumers and of the reviews of ADR 016 as the variant names them`() {
        val rows =
            checkNotNull(javaClass.getResource("/variants/hooks/hooks-changes.txt"))
                .readText()
                .lines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }

        val outcomes =
            rows.mapIndexed { index, (_, before, command) ->
                val row = fixture(work.resolve("row-$index"), "[review]\nrequired = true\n")
                if (before == "-") row.repository.git("config", "--unset", "core.hooksPath")
                val dispatcher = Dispatcher(row.root)
                dispatcher.handle(Events.parse("claude", "user-prompt-submit", row.root))
                run(row.root, command)
                val event = Events.parse("claude", "post-tool-use-bash", row.root, command = command)
                if (dispatcher.handle(event).stdout.isEmpty()) "none" else "note"
            }

        assertThat(outcomes).isEqualTo(rows.map { it.first() })
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `names a push without a review record from the reflog after a shell command and not again at the end`(
        client: String
    ) {
        handle(client, "user-prompt-submit")
        val head = reviews.commit("src/app.sh", "echo unreviewed\n")
        push("origin", "main")

        val after = shell(client)
        val stop = handle(client, "stop")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/main", head.take(12))
        assertThat(stop).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex"])
    fun `keeps the note of a push until an output with exit code 0 gives it to the user, also at the end`(
        client: String
    ) {
        val checked = fixture(work.resolve("checked"), "[review]\nrequired = true\n\n[commit]\nbody = \"bullets\"\n")
        val dispatcher = Dispatcher(checked.root)
        val event = { name: String, command: String -> Events.parse(client, name, checked.root, command = command) }
        dispatcher.handle(event("user-prompt-submit", ""))
        val head = checked.commit("src/app.sh", "echo unreviewed\n", message = "stuff")
        checked.repository.git("push", "-q", "--no-verify", "origin", "main")

        val refused = dispatcher.handle(event("post-tool-use-bash", "git commit -m stuff && git push --no-verify"))
        val stop = dispatcher.handle(event("stop", "")).stdout
        val next = dispatcher.handle(event("post-tool-use-bash", "ls")).stdout

        assertThat(refused.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(refused.stderr).contains(head.take(12))
        assertThat((Json.parse(stop) as Map<*, *>)["systemMessage"].toString()).contains(head.take(12))
        assertThat(next).isEmpty()
    }

    @Test
    fun `checks the push of a new branch from the default branch of the remote`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo branch\n")
        push("origin", "feat")

        val after = shell("codex")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @Test
    fun `names the first push to a remote, and checks a new ref of a remote without HEAD from its main`() {
        handle("claude", "user-prompt-submit")
        val mirror = work.resolve("mirror.git")
        Files.createDirectories(mirror)
        Repository.bare(mirror)
        reviews.repository.git("remote", "add", "mirror", mirror.toString())
        val head = reviews.commit("src/app.sh", "echo mirrored\n")
        push("mirror", "main")
        val first = shell("claude")
        push("mirror", "main:copy")
        val copy = shell("claude")
        val next = reviews.commit("src/app.sh", "echo topic\n")
        push("mirror", "main:topic")

        val topic = shell("claude")

        assertThat(reviews.repository.git("for-each-ref", "refs/remotes/mirror/HEAD")).isEmpty()
        assertThat(first["systemMessage"].toString())
            .contains("refs/remotes/mirror/main", head.take(12), "adversarial-review-diff")
        assertThat(copy).isEmpty()
        assertThat(topic["systemMessage"].toString())
            .contains("refs/remotes/mirror/topic", next.take(12), "adversarial-review-diff")
    }

    @Test
    fun `leaves alone a push of commits that the default branch of the remote has`() {
        handle("claude", "user-prompt-submit")
        push("origin", "main:stable")
        val head = reviews.commit("src/app.sh", "echo once\n")
        push("origin", "main")
        val main = shell("claude")
        push("origin", "main:stable")

        val stable = shell("claude")

        assertThat(main["systemMessage"].toString()).contains("refs/remotes/origin/main", head.take(12))
        assertThat(stable).isEmpty()
    }

    @Test
    fun `names a push after its reflog was deleted and created again between two checks`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("checkout", "-q", "-b", "feat")
        reviews.commit("src/app.sh", "echo first\n")
        push("origin", "feat")
        reviews.commit("src/app.sh", "echo second\n")
        push("origin", "feat")
        shell("claude")
        push("origin", "--delete", "feat")
        val head = reviews.commit("src/app.sh", "echo third\n")
        push("origin", "feat")

        val after = shell("claude")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @Test
    fun `checks a push where the upstream commit requires review records and HEAD turns them off`() {
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews\n\n- Pause the reviews")
        handle("claude", "user-prompt-submit")
        val head = reviews.commit("src/app.sh", "echo paused\n")
        push("origin", "HEAD:refs/heads/paused")

        val after = shell("claude")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/paused", head.take(12))
    }

    @Test
    fun `names a push between two turns at the end of the next turn, and leaves a covered push alone`() {
        handle("claude", "user-prompt-submit")
        val base = reviews.head()
        val reviewed = reviews.commit("src/app.sh", "echo two\n")
        reviews.record(base, reviewed)
        reviews.repository.git("push", "-q", "origin", "main")
        val covered = shell("claude")
        handle("claude", "stop")
        val head = reviews.commit("src/app.sh", "echo three\n")
        push("origin", "main")

        handle("codex", "user-prompt-submit")
        val stop = handle("codex", "stop")

        assertThat(covered).isEmpty()
        assertThat(stop["systemMessage"].toString()).contains(head.take(12))
    }

    @Test
    fun `starts the check at the first prompt after the pushes that came before it`() {
        reviews.commit("src/app.sh", "echo early\n")
        push("origin", "main")

        handle("claude", "user-prompt-submit")
        val after = shell("claude")

        assertThat(after).isEmpty()
    }

    private fun run(
        root: Path,
        command: String
    ) {
        val builder = ProcessBuilder("sh", "-c", command).directory(root.toFile())
        builder.environment().putAll(isolatedGit(root, emptyList()).environment())
        val process = builder.redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { "$command: $output" }
    }

    private companion object {
        const val TIMEOUT = 60L
    }

    @Test
    fun `A10 checks a push by the rules of its old commit, also after the push turned the records off`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        val head = reviews.commit("src/app.sh", "echo off\n")
        push("origin", "main")

        handle("codex", "user-prompt-submit")
        val after = shell("codex")

        assertThat(after["systemMessage"].toString()).contains("refs/remotes/origin/main", head.take(12))
    }

    @Test
    fun `After-N2 checks a change of the hooks from the start of a turn again before it shows it`() {
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "--unset", "core.hooksPath")
        handle("claude", "user-prompt-submit")
        reviews.repository.git("config", "core.hooksPath", ".githooks")

        val after = shell("claude")

        assertThat(after).isEmpty()
    }
}
