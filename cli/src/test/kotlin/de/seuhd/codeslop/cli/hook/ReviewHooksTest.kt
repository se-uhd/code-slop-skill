package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The hooks of ADR 016 in the worktree of the working directory of an event, or in the project of the session for a
 * working directory outside its repository. They start only where the turn requires review records or the check ran.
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
    fun `guards a push in a linked worktree by the rules of its branch, not by those of the project`() {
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

    private companion object {
        const val REQUIRED = "[review]\nrequired = true\n"
        const val PAUSED = "[review]\nrequired = false\n"
    }
}
