package de.seuhd.codeslop.cli.hook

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
 * Pushes that no review record covers, found in the reflogs below `refs/remotes/` after the entries that the last check
 * read (ADR 016). The repository requires review records and has pushed main to `origin`.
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
        // git remote add refuses team while team/origin exists, but the configuration can hold both remotes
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
    fun `takes the default branch from the HEAD of the clone, without a read of the remote`() {
        val start = reviews.head()
        reviews.repository.write("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.commit("chore: pause reviews on main\n\n- Pause the reviews")
        reviews.repository.git("push", "-q", "origin", "main", "$start:refs/heads/adopt")
        reviews.repository.git("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/main")
        val read = reflogs().lasts
        reviews.repository.git("checkout", "-q", "-b", "topic")
        reviews.commit("src/app.sh", "echo topic\n")
        reviews.repository.git("push", "-q", "origin", "topic")
        Files.move(work.resolve("remote.git"), work.resolve("away.git"))

        assertThat(reflogs().notes(read)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `reads the rules of a new branch from main of a remote without HEAD, or else from master`(main: Boolean) {
        val start = reviews.head()
        reviews.repository.git("checkout", "-q", "-b", "old")
        val paused = reviews.commit("code-slop.toml", "[review]\nrequired = false\n")
        reviews.repository.git("push", "-q", "-u", "origin", "old")
        reviews.repository.git("push", "-q", "origin", "$start:refs/heads/master")
        reviews.git(work.resolve("remote.git"), "symbolic-ref", "HEAD", "refs/heads/master")
        if (main) {
            reviews.repository.git("push", "-q", "--force", "origin", "$paused:refs/heads/main")
        } else {
            reviews.repository.git("push", "-q", "origin", "--delete", "main")
        }
        val read = reflogs().lasts
        val head = reviews.commit("src/app.sh", "echo old\n")
        reviews.repository.git("push", "-q", "origin", "old")

        val notes = reflogs().notes(read)

        if (main) {
            assertThat(notes).isEmpty()
        } else {
            assertThat(notes.single()).contains("refs/remotes/origin/old", head.take(12))
        }
    }

    @Test
    fun `names a push to a remote whose refs in the clone include no default branch as one it could not check`() {
        reviews.repository.git("checkout", "-q", "--orphan", "plain")
        reviews.repository.git("rm", "-q", "-r", "-f", ".")
        reviews.commit("README.md", "# plain\n")
        reviews.repository.git("push", "-q", "origin", "plain")
        reviews.git(work.resolve("remote.git"), "symbolic-ref", "HEAD", "refs/heads/plain")
        reviews.repository.git("push", "-q", "origin", "--delete", "main")
        val read = reflogs().lasts
        reviews.repository.git("checkout", "-q", "-b", "feat")
        val head = reviews.commit("src/app.sh", "echo plain\n")
        reviews.repository.git("push", "-q", "origin", "feat")

        assertThat(reflogs().notes(read).single()).contains("refs/remotes/origin/feat", head.take(12))
    }

    @ParameterizedTest
    @ValueSource(strings = ["files", "reftable"])
    fun `names the pushes after the entry that a check read, also where a later push restores its commit`(
        format: String
    ) {
        // ADR-016 a reftable repository has no reflog files, so the reflogs come from Git
        if (format != "files") reviews.repository.git("refs", "migrate", "--ref-format=$format")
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

        /** A reflog timestamp in seconds, so that a test controls which pushes share one second. */
        const val TIME = 2_000_000_000L
    }
}
