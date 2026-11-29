package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The text that names a word or a symbol instead of using it. Such text is the first column of a table of short labels,
 * a symbol that is no emoji, or a sentence in the words of a specification.
 */
class MentionsTest {
    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        passages: List<Passage>
    ): List<Int> = Writing(listOf(rules.getValue(id))).findings(passages, Detection.entries.toSet()).map { it.line }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    @Test
    fun `the first column of a table of short labels names its words, and a column of sentences is prose`() {
        val labels =
            doc(
                "| Restricted | Preferred alternative(s) |\n|---|---|\n| utilize | use |\n" +
                    "| leverage | use, apply |\n\n" +
                    "| Symbol | Meaning |\n|---|---|\n| ↑n | ahead of remote by `n` commits |\n" +
                    "| … | there are some untracked files |"
            )
        val sentences =
            doc(
                "| Note | Value |\n|---|---|\n| The tool works — and it flushes the cache at the end. | 1 |\n" +
                    "| A | the tool utilizes it |"
            )

        assertThat(found("W18", labels) + found("W1", labels)).isEmpty()
        assertThat(found("W1", sentences) + found("W18", sentences)).containsExactly(3, 4)
    }

    @Test
    fun `W2 finds an emoji by its Unicode properties, and a symbol of text such as a ballot X passes`() {
        val commit =
            Sources.commit(
                "c",
                "fix: label the formulae\n\n- The only hint was a ✘ in the Requirements section\n" +
                    "- A ✔ marks a pass\n- Add the label ✨\n- ✔️ tests pass"
            )

        assertThat(found("W2", commit)).containsExactly(5, 6)
    }

    @Test
    fun `a sentence with a keyword of BCP 14 keeps the words of the specification that it states`() {
        val comments =
            listOf(
                Passage(
                    TextKind.COMMENT,
                    "a.go",
                    1,
                    listOf(
                        "Implementations SHOULD utilize UUID version 7 over versions 1 and 6.",
                        "The generator utilizes the clock. It should utilize the clock."
                    )
                )
            )

        assertThat(found("W18", comments)).containsExactly(2, 2)
    }
}
