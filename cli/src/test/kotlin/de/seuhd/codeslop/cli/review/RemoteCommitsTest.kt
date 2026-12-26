package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.ReviewRequirement
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.PUSH_CHECK_SECONDS
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The default branch of a remote (ADR 009): the first of HEAD, main, and master, in the refs that the remote advertises
 * for `check-push` and in `refs/remotes/<remote>/` for the hooks and `write-review-record`.
 */
@Timeout(value = PUSH_CHECK_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RemoteCommitsTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work, PAUSED).apply { remote() } }

    private fun branch(
        name: String,
        config: String
    ): String {
        reviews.repository.git("checkout", "-q", "-b", name, "main")
        reviews.repository.write("code-slop.toml", config)
        reviews.repository.write("src/$name.sh", "echo $name\n")
        reviews.repository.commit("chore: start $name\n\n- Start the branch $name")
        val commit = reviews.head()
        reviews.repository.git("update-ref", "refs/remotes/origin/$name", commit)
        return commit
    }

    @Test
    fun `takes the default branch of a remote from its HEAD, or else from main, or else from master`() {
        val develop = branch("develop", REQUIRED)
        val none = RemoteCommits.defaults(reviews.root)
        val master = branch("master", REQUIRED)
        val fromMaster = RemoteCommits.defaults(reviews.root)
        val main = reviews.repository.git("rev-parse", "main")
        reviews.repository.git("update-ref", "refs/remotes/origin/main", main)
        val fromMain = RemoteCommits.defaults(reviews.root)
        reviews.repository.git("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/develop")
        val fromHead = RemoteCommits.defaults(reviews.root)

        assertThat(none).isEmpty()
        assertThat(fromMaster).isEqualTo(mapOf("origin" to master))
        assertThat(fromMain).isEqualTo(mapOf("origin" to main))
        assertThat(fromHead).isEqualTo(mapOf("origin" to develop))
        assertThat(ReviewRequirement.deciding(reviews.root).keys).containsExactly(develop)
    }

    @Test
    fun `takes main where the HEAD of a remote names a branch that a fetch with prune deleted`() {
        branch("develop", REQUIRED)
        val main = reviews.repository.git("rev-parse", "main")
        reviews.repository.git("update-ref", "refs/remotes/origin/main", main)
        reviews.repository.git("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/develop")
        reviews.repository.git("update-ref", "-d", "refs/remotes/origin/develop")

        assertThat(RemoteCommits.defaults(reviews.root)).isEqualTo(mapOf("origin" to main))
    }

    @Test
    fun `reads the configuration of a commit whose tree the clone lacks as unreadable, without a fetch`() {
        reviews.repository.git("push", "-q", "-u", "origin", "main")
        val fetched = work.resolve("fetched")
        val clone =
            reviews.partialClone(work.resolve("clone"), fetched, "tree:0") {
                reviews.commit("src/app.sh", "echo later\n")
                reviews.repository.git("push", "-q", "origin", "main")
            }
        reviews.git(clone, "remote", "set-head", "origin", "-d")

        val deciding = ReviewRequirement.deciding(clone)

        assertThat(deciding.values).containsExactly(Config.UNREADABLE)
        assertThat(fetched).doesNotExist()
    }

    @Test
    fun `names no user information of the URL where git ls-remote fails or where the remote has no default branch`() {
        val commit = reviews.head()
        val update = PushCheck.Update("refs/heads/topic", commit, "refs/heads/topic", "0".repeat(40))
        val url = "nope://oauth2:secret-token@example.invalid/repo.git"
        val remotes = RemoteCommits(Trees(reviews.root))

        val rows =
            listOf(remotes.source(update, url), remotes.source(update, mapOf("refs/heads/topic" to commit), url))
                .map { it.failure.orEmpty() }

        assertThat(rows.flatMap(OutputRows::placesAndKinds)).containsExactly(
            "refs/heads/topic" to "unreachable-remote",
            "refs/heads/topic" to "remote-without-default-branch"
        )
        assertThat(rows).allSatisfy {
            assertThat(it).contains("nope://example.invalid/repo.git").doesNotContain("secret-token", "oauth2")
        }
        assertThat(listOf("git@example.org:repo.git", "/srv/repo.git").map(RemoteCommits::redacted))
            .containsExactly("git@example.org:repo.git", "/srv/repo.git")
    }

    @Test
    fun `stops the check where git ls-remote fails, runs it once per remote, and counts an empty answer as no refs`() {
        val update = PushCheck.Update("refs/heads/topic", reviews.head(), "refs/heads/topic", "0".repeat(40))
        val remotes = RemoteCommits(Trees(reviews.root))
        val sources = listOf("missing.git", "remote.git").map { remotes.source(update, work.resolve(it).toString()) }
        reviews.git(work, "init", "-q", "--bare", "missing.git")

        val again = remotes.source(update, work.resolve("missing.git").toString())

        assertThat(listOf(sources[0], again).flatMap { OutputRows.placesAndKinds(it.failure.orEmpty()) })
            .containsExactly(
                "refs/heads/topic" to "unreachable-remote",
                "refs/heads/topic" to "unreachable-remote"
            )
        assertThat(sources[1]).isEqualTo(RemoteCommits.Source(emptyList()))
    }

    @Test
    fun `lists the refs of the push URL that the hook gets, also where the pushurl of a remote differs from its url`() {
        val fork = work.resolve("fork.git").toString()
        reviews.git(work, "init", "-q", "--bare", "fork.git")
        reviews.repository.git("push", "-q", fork, "main")
        reviews.repository.git("remote", "set-url", "--push", "origin", fork)
        val update = PushCheck.Update("refs/heads/topic", reviews.head(), "refs/heads/topic", "0".repeat(40))

        val source = RemoteCommits(Trees(reviews.root)).source(update, fork)

        assertThat(source).isEqualTo(RemoteCommits.Source(listOf(reviews.head())))
    }

    @Test
    fun `orders the default branches as the pre-push hook of this repository reads the refs of the remote`() {
        val hook = Files.readString(Path.of(System.getProperty("user.dir")).parent.resolve(".githooks/pre-push"))

        val lists = Regex("""^defaults='([^']*)'$""", RegexOption.MULTILINE).findAll(hook).map { it.groupValues[1] }

        assertThat(lists.toList()).containsExactly(RemoteCommits.DEFAULT_REFS.joinToString(" "))
    }

    private companion object {
        const val REQUIRED = "[review]\nrequired = true\n"
        const val PAUSED = "[review]\nrequired = false\n"
    }
}
