package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.review.Reviews
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The pushes in the reflogs of `refs/remotes/` after the entries that a check read, which no review record covers (ADR
 * 016). The repository requires review records and has pushed main to `origin`.
 */
class PushReflogsTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy {
        Reviews(work).apply {
            remote()
            repository.git("push", "-q", "-u", "origin", "main")
        }
    }

    private fun reflogs(): PushReflogs = PushReflogs(reviews.root, reviews.root.resolve(".git"))

    private fun pushAt(
        seconds: Long,
        vararg args: String
    ) {
        val process =
            isolatedGit(reviews.root, listOf("push", "-q", *args))
                .apply { environment()["GIT_COMMITTER_DATE"] = "@$seconds +0000" }
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { "git push: $output" }
    }

    @Test
    fun `names a push to a remote whose name extends the name of another remote, with the refs of the longer one`() {
        val nested = Files.createDirectories(work.resolve("nested.git"))
        Repository.bare(nested)
        reviews.repository.git("remote", "add", "team/origin", nested.toString())
        // git remote add refuses a name that the name of another remote extends, but the configuration can hold both
        reviews.repository.git("config", "remote.team.url", work.resolve("remote.git").toString())
        reviews.repository.git("push", "-q", "team/origin", "main")
        val read = reflogs().lasts
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo nested\n")
        reviews.repository.git("push", "-q", "team/origin", "feat")

        val notes = reflogs().notes(read)

        assertThat(notes.single()).contains("refs/remotes/team/origin/feat", head.take(12), "adversarial-review-diff")
    }

    @Test
    fun `reads the rules of a new branch from the branch that the HEAD of the remote names`() {
        val start = reviews.head()
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews on main\n\n- Pause the reviews")
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.git("checkout", "-q", "-b", "trunk", start)
        reviews.repository.git("push", "-q", "origin", "trunk")
        reviews.repository.git("remote", "set-head", "origin", "trunk")
        val read = reflogs().lasts
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo trunk\n")
        reviews.repository.git("push", "-q", "origin", "feat")

        val notes = reflogs().notes(read)

        assertThat(notes.single()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @Test
    fun `names the pushes after the entry that a check read, also where a later push restores its commit`() {
        val first = reviews.commit("src/app.sh", "echo first\n")
        pushAt(TIME, "origin", "main")
        val read = reflogs().lasts
        val second = reviews.commit("src/app.sh", "echo second\n")
        pushAt(TIME + 1, "origin", "main")
        pushAt(TIME + 2, "--force", "origin", "$first:main")

        val notes = reflogs().notes(read)

        assertThat(notes.single()).contains("refs/remotes/origin/main", second.take(12))
    }

    @Test
    fun `names a push to a ref that was deleted and created again in the second of the entry that a check read`() {
        reviews.repository.git("checkout", "-q", "-b", "feat")
        reviews.commit("src/app.sh", "echo first\n")
        pushAt(TIME, "origin", "feat")
        val read = reflogs().lasts
        pushAt(TIME, "origin", "--delete", "feat")
        val head = reviews.commit("src/app.sh", "echo again\n")
        pushAt(TIME, "origin", "feat")

        val notes = reflogs().notes(read)

        assertThat(notes.single()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @Test
    fun `reads an entry of a reflog without the name and the email of the committer`() {
        val read = reflogs().lasts
        val head = reviews.commit("src/app.sh", "echo anonymous\n")
        reviews.repository.git("push", "-q", "origin", "main")
        val log = reviews.root.resolve(".git/logs/refs/remotes/origin/main")
        val lines = Files.readAllLines(log)
        val (fields, message) = lines.last().split('\t', limit = 2)
        val words = fields.split(' ')
        val anonymous = listOf(words[0], words[1], words[words.size - 2], words.last()).joinToString(" ")
        Files.write(log, lines.dropLast(1) + "$anonymous\t$message")

        val notes = reflogs().notes(read)

        assertThat(notes.single()).contains("refs/remotes/origin/main", head.take(12))
    }

    private companion object {
        const val TIMEOUT = 60L

        /** A time of the reflogs in seconds, so that a test decides which pushes share one second. */
        const val TIME = 2_000_000_000L
    }
}
