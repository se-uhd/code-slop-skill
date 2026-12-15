package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.RemoteCommits
import de.seuhd.codeslop.cli.review.Reviews
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The decision whether a configuration requires review records (ADR 016): by its key `required`, or as a configuration
 * that Git cannot read or that is not TOML.
 */
class ReviewRequirementTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `counts a configuration that requires the records, has a value of another type, is not TOML, or is unread`() {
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
    fun `counts a file of the turn that Git cannot read or that is not TOML, but not a missing file or a link out`() {
        val files =
            listOf(
                Session.Committed(NAME, REQUIRED),
                Session.Committed(NAME, PAUSED),
                Session.Committed.UNREADABLE,
                Session.Committed(NAME, "[review\n"),
                Session.Committed(null, null),
                Session.Committed(NAME, null)
            )

        assertThat(files.map { ReviewRequirement.requires(it.config(work)) })
            .containsExactly(true, false, true, true, false, false)
    }

    @Test
    fun `reads a configuration file that a partial clone lacks as unreadable, without a fetch`() {
        val reviews = Reviews(work, PAUSED).apply { remote() }
        reviews.repository.git("push", "-q", "-u", "origin", "main")
        val fetched = work.resolve("fetched")
        val clone =
            reviews.partialClone(work.resolve("clone"), fetched) {
                reviews.commit(NAME, REQUIRED)
                reviews.repository.git("push", "-q", "origin", "main")
            }

        val head = ReviewRequirement.committedFile(clone, "HEAD")
        val upstream = ReviewRequirement.committedFile(clone, "origin/main")
        val deciding = ReviewRequirement.deciding(clone)

        assertThat(head).isEqualTo(Session.Committed(NAME, PAUSED.trimEnd()))
        assertThat(upstream).isEqualTo(Session.Committed.UNREADABLE)
        assertThat(Config.committed(clone, "origin/main", RemoteCommits.reader(clone))).isSameAs(Config.UNREADABLE)
        assertThat(deciding.values).containsExactly(Config.UNREADABLE)
        assertThat(fetched).doesNotExist()
    }

    private companion object {
        const val NAME = "code-slop.toml"
        const val REQUIRED = "[review]\nrequired = true\n"
        const val PAUSED = "[review]\nrequired = false\n"
    }
}
