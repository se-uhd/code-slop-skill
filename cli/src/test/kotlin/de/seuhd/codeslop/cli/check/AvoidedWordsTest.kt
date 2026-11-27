package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AvoidedWordsTest {
    private val words =
        AvoidedWords(
            mapOf("escape hatch" to "exemption", "hatch" to "exemption", "gate" to "the check.", "→" to "->"),
            listOf("docs/adr/**")
        )

    private fun found(text: String): List<String> = words.find(text).map { it.word }

    @Test
    fun `a word matches in any case, as a whole word or with a plural suffix, and not inside another word`() {
        assertThat(found("The Gate and the gates")).containsExactly("gate")
        assertThat(found("the hatches")).containsExactly("hatch")
        assertThat(found("a gateway, a delegate, and gate_keeper")).isEmpty()
    }

    @Test
    fun `a phrase matches across spaces and hyphens, and its words then count once`() {
        assertThat(found("the escape-hatch and the Escape  hatch")).containsExactly("escape hatch")
        assertThat(found("a hatch, then an escape hatch")).containsExactly("hatch", "escape hatch")
    }

    @Test
    fun `a code span, a link target, and a URL are no prose, and a glyph matches without word boundaries`() {
        assertThat(found("`gate` [the record](docs/gate.md) https://example.org/gate")).isEmpty()
        assertThat(found("a→b")).containsExactly("→")
    }

    @Test
    fun `the replacement loses its final period, and an excluded file is not checked`() {
        assertThat(words.find("a gate").single().instead).isEqualTo("the check")
        assertThat(words.checks("docs/adr/001-a.md")).isFalse()
        assertThat(words.checks("README.md")).isTrue()
        assertThat(AvoidedWords(emptyMap()).checks("README.md")).isFalse()
    }

    @Test
    fun `reads the words and the excluded files from the table vocabulary`() {
        val config =
            Config(
                Toml.parse(
                    "[vocabulary]\nexclude = ['CHANGELOG.md']\n\n" +
                        "[vocabulary.avoid]\n\"slip past\" = \"passes unnoticed\"\n"
                )
            )

        val read = AvoidedWords.from(config)

        assertThat(read.find("errors slip past")).containsExactly(AvoidedWords.Use("slip past", "passes unnoticed"))
        assertThat(read.checks("CHANGELOG.md")).isFalse()
        assertThat(AvoidedWords.from(Config.EMPTY).find("errors slip past")).isEmpty()
    }
}
