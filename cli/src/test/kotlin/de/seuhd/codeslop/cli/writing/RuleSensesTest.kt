package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogCheck
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Lines of third-party text that the review of 2026-11-29 found among the false findings of the deterministic writing
 * rules, and lines that remain findings of the same rules. Each finding gives its line and whether it is a candidate.
 */
class RuleSensesTest {
    @TempDir
    private lateinit var dir: Path

    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        passages: List<Passage>
    ): List<Pair<Int, Boolean>> =
        Writing(listOf(rules.getValue(id))).findings(passages, Detection.entries.toSet()).map {
            it.line to it.candidate
        }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    private fun comment(vararg lines: String) =
        lines.mapIndexed { index, line -> Passage(TextKind.COMMENT, "a.go", index + 1, listOf(line)) }

    @Test
    fun `no-first-person-voice needs a verb after the pronoun I, so a numeral, a type variable, and a set pass`() {
        val others =
            comment(
                "The session on Software Architecture I",
                "func(T, I) bool reports whether the values are equal",
                "the closure operation on I, where I is a set of items",
                "LATIN SMALL LETTER I WITH GRAVE",
                "Part I and part II"
            )
        val writer = comment("I have allowed it anyway", "I also fixed the parser", "Here I was wrong", "So I'm done")

        assertThat(found("no-first-person-voice", others)).isEmpty()
        assertThat(found("no-first-person-voice", writer)).containsExactly(
            1 to false,
            2 to false,
            3 to false,
            4 to false
        )
    }

    @Test
    fun `no-question-headings keeps a heading that ends with a question mark or asks with an auxiliary in any case`() {
        val questions =
            doc(
                "## Why don't you rewrite Homebrew in Rust to make it faster?\n\n## Why sponsor Homebrew?\n\n" +
                    "## How Do I Contribute To Oh My Zsh\n\n## How Has This Been Tested\n\n" +
                    "## What About Shared Libraries\n\n### How popular is the project?\n\n## Why not use a cache\n\n" +
                    "## Why isn't the cache cleared"
            )
        val clauses = doc("## How Homebrew is different\n\n## How It Works\n\n## How the cache works (and why?)")

        assertThat(found("no-question-headings", questions)).isEmpty()
        assertThat(found("no-question-headings", clauses)).containsExactly(1 to false, 3 to false, 5 to false)
    }

    @Test
    fun `a word with a literal sense gives a candidate, and the other words of its rule stay findings`() {
        val literal =
            doc(
                "A student quietly says yes.\n\nIn-lecture cuts should be as seamless as possible.\n\n" +
                    "What reads as elegant variation.\n\nThe development/cutting-edge source of a formula.\n\n" +
                    "Test files live in `spec/`.\n\nThe function lives in the core.\n\n" +
                    "If more than one Lead Maintainer stands as a candidate."
            )
        val meant =
            doc(
                "Using Yamux is remarkably simple.\n\nA minimal, blazing-fast prompt.\n\n" +
                    "This is where the complexity actually lives.\n\nThe history serves as an index."
            )

        assertThat(
            listOf(
                "no-magic-adverbs",
                "no-promotional-language",
                "plain-location-wording",
                "plain-copula"
            ).flatMap {
                found(it, literal)
            }
        ).containsExactly(1 to true, 3 to true, 5 to true, 7 to true, 9 to true, 11 to true, 13 to true)
        assertThat(
            listOf(
                "no-magic-adverbs",
                "no-promotional-language",
                "plain-location-wording",
                "plain-copula"
            ).flatMap {
                found(it, meant)
            }
        ).containsExactly(1 to false, 3 to false, 5 to false, 7 to false)
    }

    @Test
    fun `no-inflated-verbs keeps the noun utilization, and no-figurative-jargon leaves escape hatch to repositories`() {
        val text =
            comment(
                "the idle memory utilization of a stream",
                "exec the resolved interpreter (escape hatch)",
                "It utilizes the cache under the hood"
            )

        assertThat(found("no-inflated-verbs", text) + found("no-figurative-jargon", text)).containsExactly(
            3 to false,
            3 to false
        )
    }

    @Test
    fun `no-worth-noting-phrases passes the transitions notably and crucially, which the general rules allow`() {
        val transitions = doc("Notably, the cache holds the prices.\n\nCrucially, the lock is held until the commit.")
        val leadIn = doc("Importantly, the cache holds the prices.")

        assertThat(found("no-worth-noting-phrases", transitions)).isEmpty()
        assertThat(found("no-worth-noting-phrases", leadIn)).containsExactly(1 to false)
    }

    @Test
    fun `the catalog check reports a candidate word that the words of its rule do not list`() {
        val plugin = dir.resolve("plugin")
        Files.createDirectories(plugin.resolve("rules"))
        Files.writeString(
            plugin.resolve("rules/writing.toml"),
            "[[rule]]\nid = \"no-promotional-language\"\ntitle = \"A rule\"\ndetection = \"deterministic\"\n" +
                "detector = \"words\"\n" +
                "checked-by = [\"check-markdown\"]\nkinds = [\"doc\"]\nwords = { sleek = \"a fact\" }\n" +
                "candidate-words = [\"sleek\", \"shiny\"]\n" +
                "examples = [{ kind = \"doc\", bad = \"A sleek tool.\", good = \"A tool.\" }]\n"
        )

        val violations =
            CatalogCheck(Resources(plugin), emptyList(), emptyList(), Languages.all).check(emptyMap()).violations

        assertThat(violations.map { it.message }.filter { it.startsWith("no-promotional-language:") })
            .singleElement()
            .matches { "shiny" in it && "sleek" !in it }
    }

    @Test
    fun `the holdout text names a kind with classic and a debugger with Delve, which give candidates`() {
        val names =
            doc(
                "It is a classic OAuth app, and the bundle of a classic fixture is smaller.\n\n" +
                    "- [Delve](https://github.com/go-delve/delve)\n\nThe size of Delve's executable."
            )
        val meant = doc("The app follows a classic layered design.\n\nThe guide delves into the layers.")

        assertThat(
            found("no-appeal-to-familiarity", names) + found("no-inflated-verbs", names)
        ).containsExactly(1 to true, 3 to true, 5 to true)
        assertThat(
            found("no-appeal-to-familiarity", meant) + found("no-inflated-verbs", meant)
        ).containsExactly(1 to true, 3 to false)
    }
}
