package de.seuhd.codeslop.cli.glossary

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The patterns of the terms and the first sentences of the definitions, as `scan_glossary.py` of ai-slop has them. */
class DefinitionsTest {
    @Test
    fun `an acronym matches only in capitals, a plural follows a letter, and a hyphen stands for a space`() {
        assertThat(Definitions.contains("the UI reads it", "UI")).isTrue()
        assertThat(Definitions.contains("the ui reads it", "UI")).isFalse()
        assertThat(Definitions.contains("the UIs read it", "UI")).isTrue()
        assertThat(Definitions.contains("the Tags of a release", "tag")).isTrue()
        assertThat(Definitions.contains("a t here", "T")).isTrue()
        assertThat(Definitions.contains("the W3s apply", "W3")).isFalse()
        assertThat(Definitions.contains("an exemption-comment", "exemption comment")).isTrue()
        assertThat(Definitions.contains("a b", " ")).isFalse()
    }

    @Test
    fun `the first sentence keeps an abbreviation whole and drops the emphasis and the note`() {
        assertThat(
            Definitions.statement("a vs. b list. Then more")
        ).isEqualTo("a vs. b list. Then more" to "a vs. b list.")
        assertThat(
            Definitions.statement("**bold** _term_ of x. Note: more")
        ).isEqualTo("bold term of x." to "bold term of x.")
        assertThat(Definitions.statement("one sentence")).isEqualTo("one sentence" to "one sentence")
    }

    @Test
    fun `the defects come in the order of the lines, also when two definitions contain each other's term`() {
        val glossary =
            Glossary(
                "GLOSSARY.md",
                "# G\n\n## A\n\n| Term | Definition | Code | Source |\n|---|---|---|---|\n" +
                    "| tag | label of a release tag | | |\n| release tag | tag of Git | | |\n| cache | a store | | |\n"
            )

        assertThat(Definitions.defects(glossary).map { it.kind to it.line })
            .containsExactly("mutual" to 7, "article" to 9)
    }
}
