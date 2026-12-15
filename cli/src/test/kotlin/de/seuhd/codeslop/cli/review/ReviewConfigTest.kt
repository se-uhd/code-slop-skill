package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** The keys of `[review]` with their defaults, and the keys and values that the configuration rejects (ADR 016). */
class ReviewConfigTest {
    private fun review(toml: String): ReviewConfig = ReviewConfig(Config(Toml.parse(toml)))

    @Test
    fun `has the defaults of docs-checks without the table`() {
        val review = review("")

        assertThat(listOf(review.required, review.witnessed)).containsExactly(false, false)
        assertThat(listOf(review.verifyLines, review.shortLines, review.remindCommits, review.remindHours))
            .containsExactly(200, 30, 5, 24)
        assertThat(review.exempt).isEmpty()
    }

    @Test
    fun `merges two tables into the stricter rules, with the remotes and the exemptions of both`() {
        val ref =
            review(
                "[review]\nrequired = true\nshort-lines = 10\nremotes = [\"origin\", \"mirror\"]\n" +
                    "exempt = [\"docs/**\", { path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )
        val default =
            review(
                "[review]\nwitnessed = true\nverify-lines = 50\nremotes = [\"origin\"]\n" +
                    "exempt = [{ path = \"gradle.properties\", lines = \"^version=\" }, \"gen/**\"]\n"
            )

        val stricter = ref.stricter(default)

        assertThat(listOf(stricter.required, stricter.witnessed)).containsExactly(true, true)
        assertThat(listOf(stricter.verifyLines, stricter.shortLines)).containsExactly(50, 10)
        assertThat(stricter.remotes).containsExactly("origin")
        assertThat(stricter.exempt.map { it.path.matches("gradle.properties") to it.lines?.pattern })
            .containsExactly(true to "^version=")
    }

    @Test
    fun `reads each key, and an exemption as a glob or as a path with a pattern of its lines`() {
        val review =
            review(
                "[review]\nrequired = true\nwitnessed = true\nremotes = [\"origin\"]\nverify-lines = 100\n" +
                    "short-lines = 10\nremind-commits = 3\nremind-hours = 12\n" +
                    "exempt = [\"docs/**\", { path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )

        assertThat(review.remotes).containsExactly("origin")
        assertThat(listOf(review.verifyLines, review.shortLines, review.remindCommits, review.remindHours))
            .containsExactly(100, 10, 3, 12)
        assertThat(review.exempt.map { it.path.matches("docs/a/b.md") to it.lines?.pattern })
            .containsExactly(true to null, false to "^version=")
    }

    @Test
    fun `refuses an unknown key, a value of the wrong type, a limit below 0, and an exemption without a path`() {
        listOf(
            "[review]\nrequire = true\n" to "require",
            "[review]\nrequired = \"yes\"\n" to "required",
            "[review]\nshort-lines = -1\n" to "short-lines",
            "[review]\nexempt = [{ lines = \"x\" }]\n" to "exempt",
            "[review]\nexempt = [{ path = \"a\", lines = \"(\" }]\n" to "regular expression"
        ).forEach { (toml, key) ->
            assertThatThrownBy { review(toml) }.isInstanceOf(ConfigException::class.java).hasMessageContaining(key)
        }
    }

    @Test
    fun `reads only required for the hooks, and counts a value of the wrong type there as one that requires records`() {
        val configs =
            listOf(
                "[review]\nrequired = true\n",
                "[review]\nrequired = \"true\"\n",
                "review = 1\n",
                "[review]\nrequired = false\nrequire = true\nshort-lines = -1\n",
                ""
            ).map { Config(Toml.parse(it)) }

        assertThat(configs.map(ReviewConfig::requires)).containsExactly(true, true, true, false, false)
    }
}
