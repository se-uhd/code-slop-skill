package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AvoidedWordsTest {
    private val words =
        AvoidedWords(mapOf("escape hatch" to "exemption", "hatch" to "exemption", "gate" to "the check.", "→" to "->"))

    private fun found(text: String): List<String> = words.find(text).map { it.word }

    @Test
    fun `a word matches as a whole word in any case, and not as a part of another word`() {
        assertThat(found("The Gate, a gate-keeper")).containsExactly("gate")
        assertThat(found("the gates, a gateway, a delegate, and gate_keeper")).isEmpty()
    }

    @Test
    fun `the words of a phrase match across any space, and a word inside the phrase then counts once`() {
        assertThat(found("the Escape  hatch")).containsExactly("escape hatch")
        assertThat(found("a hatch, then an escape hatch, and an escape-hatch")).containsExactly("hatch", "escape hatch")
    }

    @Test
    fun `a word that starts or ends a longer phrase of the vocabulary counts only outside the phrase`() {
        val nested = AvoidedWords(mapOf("escape" to "a", "escape hatch" to "b", "hatch" to "c"))

        assertThat(nested.find("an escape hatch").map { it.word }).containsExactly("escape hatch")
        assertThat(nested.find("an escape, an escape hatch").map { it.word }).containsExactly("escape", "escape hatch")
    }

    @Test
    fun `a code span, a link target, and a URL are no prose, and a glyph matches without word boundaries`() {
        assertThat(found("`gate` [the record](docs/gate.md) https://example.org/gate")).isEmpty()
        assertThat(found("a→b")).containsExactly("→")
    }

    @Test
    fun `the text to use instead loses its final period`() {
        assertThat(words.find("a gate").single().instead).isEqualTo("the check")
        assertThat(words.isEmpty).isFalse()
        assertThat(AvoidedWords(mapOf(" " to "x")).isEmpty).isTrue()
    }

    @Test
    fun `reads the words from the table vocabulary avoid`() {
        val config = Config(Toml.parse("[vocabulary.avoid]\n\"slip past\" = \"passes unnoticed\"\n"))

        assertThat(AvoidedWords.from(config).find("errors slip past"))
            .containsExactly(AvoidedWords.Use("slip past", "passes unnoticed"))
        assertThat(AvoidedWords.from(Config.EMPTY).isEmpty).isTrue()
    }
}
