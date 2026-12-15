package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hooks of ADR 016 in the worktree that contains the working directory of an event, or in the project of the
 * session when the working directory is outside its repository. They start only where the turn requires review
 * records or the check ran. The prompt decides for the turn, and every hook of the turn reads that decision.
 */
class ReviewHooksTest {
    @TempDir
    lateinit var work: Path

    private fun fixture(
        dir: Path,
        config: String
    ): Reviews =
        Reviews(dir, config).apply {
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
        }

    private fun handle(
        project: Path,
        name: String,
        cwd: Path,
        command: String = "ls"
    ): Map<*, *> {
        val stdout = Dispatcher(project).handle(Events.parse("claude", name, cwd, command = command)).stdout
        return if (stdout.isEmpty()) emptyMap<String, Any>() else Json.parse(stdout) as Map<*, *>
    }

    private fun decision(output: Map<*, *>): Any? =
        (output["hookSpecificOutput"] as? Map<*, *>)?.get("permissionDecision")

    @Test
    fun `guards a push of the project from a working directory outside its repository`() {
        val reviews = fixture(work, REQUIRED)
        val outside = Files.createDirectories(work.resolve("outside"))

        val output = handle(reviews.root, "pre-tool-use-bash", outside, "git -C ${reviews.root} push --no-verify")

        assertThat(decision(output)).isEqualTo("deny")
    }

    @Test
    fun `decides by the worktree of the event in a session that no prompt started`() {
        val reviews = fixture(work, PAUSED)
        reviews.repository.git("checkout", "-q", "-b", "side")
        reviews.repository.write("code-slop.toml", REQUIRED)
        reviews.repository.commit("chore: require reviews\n\n- Require the reviews")
        reviews.repository.git("checkout", "-q", "main")
        val side = work.resolve("side")
        reviews.repository.git("worktree", "add", "-q", side.toString(), "side")

        val linked = handle(reviews.root, "pre-tool-use-bash", side.toRealPath(), "git push --no-verify origin side")
        val main = handle(reviews.root, "pre-tool-use-bash", reviews.root, "git push --no-verify origin main")

        assertThat(decision(linked)).isEqualTo("deny")
        assertThat(main).isEmpty()
    }

    @Test
    fun `keeps the decision of the prompt for the turn after a remote ref changes so that the guard applies`() {
        val reviews = fixture(work, PAUSED)
        handle(reviews.root, "user-prompt-submit", reviews.root)
        reviews.commit("code-slop.toml", REQUIRED)
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.git("reset", "-q", "--hard", "HEAD~1")
        reviews.repository.git("branch", "-q", "--unset-upstream")
        val push = "git push --no-verify origin HEAD:topic"

        val turn = handle(reviews.root, "pre-tool-use-bash", reviews.root, push)
        handle(reviews.root, "user-prompt-submit", reviews.root)
        val next = handle(reviews.root, "pre-tool-use-bash", reviews.root, push)

        assertThat(turn).isEmpty()
        assertThat(decision(next)).isEqualTo("deny")
    }

    @Test
    fun `counts a value of the wrong type in review required as one that requires the records, from the next prompt`() {
        val reviews = fixture(work, PAUSED)
        handle(reviews.root, "user-prompt-submit", reviews.root)
        val marked = Files.exists(unguarded(reviews.root))
        reviews.commit("code-slop.toml", "[review]\nrequired = \"true\"\n")

        val prompt = runCatching { handle(reviews.root, "user-prompt-submit", reviews.root) }
        val push = handle(reviews.root, "pre-tool-use-bash", reviews.root, "git push --no-verify origin main")

        assertThat(marked).isTrue()
        assertThat(prompt.exceptionOrNull()).isInstanceOf(ConfigException::class.java)
        assertThat(Files.exists(unguarded(reviews.root))).isFalse()
        assertThat(decision(push)).isEqualTo("deny")
    }

    @Test
    fun `keeps the guard on after a rewrite of the checks in the record and after a prompt at which the CLI failed`() {
        val all = listOf(fixture(work.resolve("required"), REQUIRED), fixture(work.resolve("paused"), PAUSED))
        all.forEach { handle(it.root, "user-prompt-submit", it.root) }
        val record = all[0].root.resolve(".git/code-slop/session-s-claude.json")
        Files.writeString(record, Files.readString(record).replace("\"checks\"", "\"validations\""))
        Files.delete(unguarded(all[1].root))

        val pushes = all.map { handle(it.root, "pre-tool-use-bash", it.root, "git push --no-verify origin main") }

        assertThat(pushes.map(::decision)).containsExactly("deny", "deny")
    }

    @Test
    fun `runs the push watch after a shell command and at the end of a turn on a value of the wrong type`() {
        val reviews = fixture(work, "[review]\nrequired = \"true\"\n")

        val after = runCatching { handle(reviews.root, "post-tool-use-bash", reviews.root) }
        val stop = runCatching { handle(reviews.root, "stop", reviews.root) }

        assertThat(listOf(after, stop)).allMatch { it.isSuccess }
        assertThat(PushWatch.audited(reviews.root)).isTrue()
    }

    @Test
    fun `keeps a state of the check only in a repository that requires review records`() {
        val paused = fixture(work.resolve("paused"), PAUSED)
        val required = fixture(work.resolve("required"), REQUIRED)

        for (root in listOf(paused.root, required.root)) {
            handle(root, "user-prompt-submit", root)
            handle(root, "post-tool-use-bash", root)
        }

        assertThat(listOf(paused, required).map { PushWatch.audited(it.root) }).containsExactly(false, true)
    }

    @Test
    fun `names a push after a shell command in a working directory outside the repository of the project`() {
        val reviews = fixture(work, REQUIRED)
        val outside = Files.createDirectories(work.resolve("outside"))
        handle(reviews.root, "user-prompt-submit", outside)
        val head = reviews.commit("src/app.sh", "echo outside\n")
        reviews.repository.git("push", "-q", "origin", "main")

        val output = handle(reviews.root, "post-tool-use-bash", outside, "git -C ${reviews.root} push")

        assertThat(output["systemMessage"].toString()).contains("refs/remotes/origin/main", head.take(12))
    }

    @Test
    fun `marks a prompt unguarded for the launcher unless the turn or an upstream commit requires records`() {
        val paused = fixture(work.resolve("paused"), PAUSED)
        val required = fixture(work.resolve("required"), REQUIRED)
        val upstream = fixture(work.resolve("upstream"), REQUIRED)
        upstream.commit("code-slop.toml", PAUSED)
        val all = listOf(paused, required, upstream)

        all.forEach { handle(it.root, "user-prompt-submit", it.root) }

        assertThat(all.map { Files.exists(unguarded(it.root)) }).containsExactly(true, false, false)
    }

    @Test
    fun `guards a branch without the configuration while the default branch of the remote requires review records`() {
        val reviews = fixture(work, REQUIRED)
        reviews.repository.git("checkout", "-q", "-b", "release")
        reviews.repository.git("rm", "-q", "code-slop.toml")
        reviews.repository.commit("chore: drop the configuration\n\n- Drop the configuration")
        reviews.repository.git("push", "-q", "-u", "origin", "release")

        handle(reviews.root, "user-prompt-submit", reviews.root)
        val push = handle(reviews.root, "pre-tool-use-bash", reviews.root, "git push --no-verify origin release")

        assertThat(Files.exists(unguarded(reviews.root))).isFalse()
        assertThat(decision(push)).isEqualTo("deny")
    }

    @Test
    fun `reads the default branch of a remote from its HEAD, or else from main, or else from master`() {
        val reviews = fixture(work, PAUSED)
        reviews.repository.git("checkout", "-q", "-b", "side")
        reviews.commit("code-slop.toml", REQUIRED)
        reviews.repository.git("checkout", "-q", "main")
        reviews.repository.git("remote", "add", "mirror", work.resolve("mirror.git").toString())
        val marked = {
            handle(reviews.root, "user-prompt-submit", reviews.root)
            Files.exists(unguarded(reviews.root))
        }

        val none = marked()
        reviews.repository.git("update-ref", "refs/remotes/mirror/develop", "side")
        val develop = marked()
        reviews.repository.git("update-ref", "refs/remotes/mirror/master", "side")
        val master = marked()
        reviews.repository.git("update-ref", "refs/remotes/mirror/main", "main")
        val main = marked()
        reviews.repository.git("symbolic-ref", "refs/remotes/mirror/HEAD", "refs/remotes/mirror/develop")
        val head = marked()

        assertThat(listOf(none, develop, master, main, head)).containsExactly(true, true, false, true, false)
    }

    @Test
    fun `counts a configuration that a partial clone lacks as one that requires the records, without a fetch`() {
        val reviews = fixture(work, PAUSED)
        val fetched = work.resolve("fetched")
        val root =
            reviews.partialClone(work.resolve("clone"), fetched) {
                reviews.commit("code-slop.toml", REQUIRED)
                reviews.repository.git("push", "-q", "origin", "main")
            }

        handle(root, "user-prompt-submit", root)
        val push = handle(root, "pre-tool-use-bash", root, "git push --no-verify origin main")

        assertThat(Files.exists(unguarded(root))).isFalse()
        assertThat(decision(push)).isEqualTo("deny")
        assertThat(fetched).doesNotExist()
    }

    @Test
    fun `writes the hooks of each worktree at a prompt where the guard no longer applies, after an earlier check`() {
        val reviews = fixture(work, REQUIRED)
        handle(reviews.root, "user-prompt-submit", reviews.root)
        reviews.commit("code-slop.toml", PAUSED)
        reviews.repository.git("push", "-q", "origin", "main")
        val elsewhere = work.resolve("elsewhere").toString()
        reviews.repository.git("config", "core.hooksPath", elsewhere)

        handle(reviews.root, "user-prompt-submit", reviews.root)

        assertThat(Files.exists(unguarded(reviews.root))).isTrue()
        assertThat(reviews.root.resolve(".git/code-slop/guard")).content().contains("$elsewhere|")
    }

    private fun unguarded(root: Path): Path = root.resolve(".git/code-slop/session-s-claude.unguarded")

    private companion object {
        const val REQUIRED = "[review]\nrequired = true\n"
        const val PAUSED = "[review]\nrequired = false\n"
    }
}
