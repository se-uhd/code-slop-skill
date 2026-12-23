package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** The keys of `[review]` with their defaults, and the keys and values that the configuration rejects (ADR 009). */
class ReviewConfigTest {
    private fun review(toml: String): ReviewConfig = ReviewConfig(Config(Toml.parse(toml)))

    @Test
    fun `has the defaults of docs-checks without the table`() {
        val review = review("")

        assertThat(review.required).isFalse()
        assertThat(review.shortLines).isEqualTo(100)
        assertThat(review.exempt).isEmpty()
        assertThat(listOf("AGENTS.md", "pkg/AGENTS.md", "CLAUDE.md").map { path -> instruction(review, path) })
            .containsExactly(true, true, false)
    }

    @Test
    fun `reads the instructions for an agent as globs in place of the default, and refuses another type`() {
        val review = review("[review]\ninstructions = [\"CLAUDE.md\", \"skills/**/*.md\"]\n")

        val paths = listOf("CLAUDE.md", "skills/review/SKILL.md", "skills/review/run.py", "AGENTS.md")

        assertThat(paths.map { instruction(review, it) }).containsExactly(true, true, false, false)
        assertThatThrownBy { review("[review]\ninstructions = \"CLAUDE.md\"\n") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageContaining("instructions")
    }

    private fun instruction(
        review: ReviewConfig,
        path: String
    ): Boolean = review.instructions.any { it.matches(path) }

    @Test
    fun `merges two tables into the stricter rules, with the remotes and the exemptions of both`() {
        val ref =
            review(
                "[review]\nrequired = true\nshort-lines = 10\nremotes = [\"origin\", \"mirror\"]\n" +
                    "exempt = [\"docs/**\", { path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )
        val default =
            review(
                "[review]\nremotes = [\"origin\"]\n" +
                    "exempt = [{ path = \"gradle.properties\", lines = \"^version=\" }, \"gen/**\"]\n"
            )

        val stricter = ref.stricter(default)

        assertThat(stricter.required).isTrue()
        assertThat(listOf(stricter.shortLines, default.stricter(ref).shortLines)).containsExactly(10, 10)
        assertThat(stricter.remotes).containsExactly("origin")
        assertThat(stricter.exempt.map { it.path.matches("gradle.properties") to it.lines?.pattern })
            .containsExactly(true to "^version=")
    }

    @Test
    fun `reads each key, and an exemption as a glob or as a path with a pattern of its lines`() {
        val review =
            review(
                "[review]\nrequired = true\nremotes = [\"origin\"]\n" +
                    "short-lines = 10\n" +
                    "exempt = [\"docs/**\", { path = \"gradle.properties\", lines = \"^version=\" }]\n"
            )

        assertThat(review.remotes).containsExactly("origin")
        assertThat(review.shortLines).isEqualTo(10)
        assertThat(review.exempt.map { it.path.matches("docs/a/b.md") to it.lines?.pattern })
            .containsExactly(true to null, false to "^version=")
    }

    @Test
    fun `refuses an unknown key, a value of the wrong type, a limit below 0, and an exemption without a path`() {
        listOf(
            "[review]\nrequire = true\n" to "require",
            "[review]\nverify-lines = 200\n" to "verify-lines",
            "[review]\nremind-commits = 5\n" to "remind-commits",
            "[review]\nremind-hours = 12\n" to "remind-hours",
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
