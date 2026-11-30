package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The edges of the types of `[writing]`: the ends of the ranges, the words of a reason, and the elements of a list. */
class WritingSettingsTest {
    private fun table(toml: String) = Config(Toml.parse("[writing]\n$toml")).table("writing")

    private fun problems(toml: String) = WritingSettings.problems(table(toml), 35)

    @Test
    fun `a maximum takes the range from one word to the maximum of the rule, and a reason of two words`() {
        assertThat(problems("max-sentence-words = 1\n")).isEmpty()
        assertThat(problems("max-sentence-words = 35\n")).isEmpty()
        assertThat(problems("max-sentence-words = 36\n")).hasSize(1)
        assertThat(problems("max-sentence-words = { words = 50, reason = 'two words' }\n")).isEmpty()
        assertThat(problems("max-sentence-words = { words = 50, reason = ' one ' }\n")).hasSize(1)
        assertThat(problems("max-sentence-words = { words = 0, reason = 'two words' }\n")).hasSize(1)
        assertThat(WritingSettings.maxSentenceWords(table("max-sentence-words = 20\n"))).isEqualTo(20)
        assertThat(WritingSettings.maxSentenceWords(table("max-sentence-words = { words = 50, reason = 'a b' }\n")))
            .isEqualTo(50)
        assertThat(WritingSettings.maxSentenceWords(table(""))).isNull()
    }

    @Test
    fun `every kind is a string, and a rule turned off with a boolean and a reason is no problem`() {
        assertThat(problems("kinds = ['comment', 1]\n")).hasSize(1)
        assertThat(problems("kinds = []\n")).isEmpty()
        assertThat(problems("[writing.rules.no-magic-adverbs]\nenabled = false\nreason = 'a reason'\n")).isEmpty()
        assertThat(problems("[writing.rules.no-magic-adverbs]\nreason = 'a reason'\n")).isEmpty()
    }
}
