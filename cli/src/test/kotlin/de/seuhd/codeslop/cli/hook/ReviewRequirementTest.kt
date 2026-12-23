package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The decision whether a push needs review records (ADR 009). The key `required` of HEAD, of the upstream commit, or of
 * the default branch of a remote decides, and so does a configuration that Git cannot read or that is not TOML.
 */
class ReviewRequirementTest {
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

    @Test
    fun `counts a configuration that requires the records, is of another type, not TOML, or unread`() {
        val configs =
            buildList {
                listOf(REQUIRED, PAUSED, "[review]\nrequired = \"true\"\n", "[review\n").mapTo(this) {
                    Config.parse(work, NAME, it)
                }
                add(Config.UNREADABLE)
                add(Config.EMPTY)
            }

        assertThat(configs.map(ReviewRequirement::requires)).containsExactly(true, false, true, true, true, false)
    }

    @Test
    fun `applies where HEAD or its upstream commit requires the records, and not where both pause them`() {
        val paused = fixture(work.resolve("paused"), PAUSED)
        val required = fixture(work.resolve("required"), REQUIRED)
        val upstream = fixture(work.resolve("upstream"), REQUIRED)
        upstream.commit("code-slop.toml", PAUSED)

        val applies = listOf(paused, required, upstream).map { ReviewRequirement.applies(it.root) }

        assertThat(applies).containsExactly(false, true, true)
    }

    @Test
    fun `applies on a branch without the configuration while the default branch of the remote requires the records`() {
        val reviews = fixture(work, REQUIRED)
        reviews.repository.git("checkout", "-q", "-b", "release")
        reviews.repository.git("rm", "-q", "code-slop.toml")
        reviews.repository.commit("chore: drop the configuration\n\n- Drop the configuration")
        reviews.repository.git("push", "-q", "-u", "origin", "release")

        assertThat(ReviewRequirement.applies(reviews.root)).isTrue()
    }

    @Test
    fun `reads the default branch of a remote from its HEAD, or else from main, or else from master`() {
        val reviews = fixture(work, PAUSED)
        reviews.repository.git("checkout", "-q", "-b", "side")
        reviews.commit("code-slop.toml", REQUIRED)
        reviews.repository.git("checkout", "-q", "main")
        reviews.repository.git("remote", "add", "mirror", work.resolve("mirror.git").toString())
        val applies = { ReviewRequirement.applies(reviews.root) }

        val none = applies()
        reviews.repository.git("update-ref", "refs/remotes/mirror/develop", "side")
        val develop = applies()
        reviews.repository.git("update-ref", "refs/remotes/mirror/master", "side")
        val master = applies()
        reviews.repository.git("update-ref", "refs/remotes/mirror/main", "main")
        val main = applies()
        reviews.repository.git("symbolic-ref", "refs/remotes/mirror/HEAD", "refs/remotes/mirror/develop")
        val head = applies()

        assertThat(listOf(none, develop, master, main, head)).containsExactly(false, false, true, false, true)
    }

    @Test
    fun `reads a configuration file that a partial clone lacks as unreadable, without a fetch`() {
        val reviews = fixture(work, PAUSED)
        val fetched = work.resolve("fetched")
        val clone =
            reviews.partialClone(work.resolve("clone"), fetched) {
                reviews.commit(NAME, REQUIRED)
                reviews.repository.git("push", "-q", "origin", "main")
            }

        val head = ReviewRequirement.config(clone)
        val upstream = ReviewRequirement.config(clone, "origin/main")
        val deciding = ReviewRequirement.deciding(clone)

        assertThat(head.bool("review.required")).isFalse()
        assertThat(upstream).isSameAs(Config.UNREADABLE)
        assertThat(Config.committed(clone, "origin/main", RemoteCommits.reader(clone))).isSameAs(Config.UNREADABLE)
        assertThat(deciding.values).containsExactly(Config.UNREADABLE)
        assertThat(ReviewRequirement.applies(clone)).isTrue()
        assertThat(fetched).doesNotExist()
    }

    private companion object {
        const val NAME = "code-slop.toml"
        const val REQUIRED = "[review]\nrequired = true\n"
        const val PAUSED = "[review]\nrequired = false\n"
    }
}
