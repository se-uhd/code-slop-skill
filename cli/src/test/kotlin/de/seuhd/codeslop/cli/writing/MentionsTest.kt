package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Text that names a word or a symbol instead of using it. Such text is the first column of a table of short labels, a
 * symbol that is not an emoji, or a sentence with a BCP 14 keyword that keeps the wording of its specification.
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

        assertThat(found("no-inflated-verbs", labels) + found("no-typographic-characters", labels)).isEmpty()
        assertThat(
            found("no-typographic-characters", sentences) + found("no-inflated-verbs", sentences)
        ).containsExactly(3, 4)
    }

    @Test
    fun `no-emoji-in-messages finds an emoji by its Unicode properties, and a text symbol such as a ballot X passes`() {
        val commit =
            Sources.commit(
                "c",
                "fix: label the formulae\n\n- The only hint was a ✘ in the Requirements section\n" +
                    "- A ✔ marks a pass\n- Add the label ✨\n- ✔️ tests pass"
            )

        assertThat(found("no-emoji-in-messages", commit)).containsExactly(5, 6)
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
                        "The generator utilizes the clock. It should utilize the clock.",
                        "It MUST stop. The generator utilizes the clock. It SHOULD stop."
                    )
                )
            )

        assertThat(found("no-inflated-verbs", comments)).containsExactly(2, 2, 3)
    }

    @Test
    fun `an emoji after an article or of names the symbol, and the text of a key element is code`() {
        val commit =
            Sources.commit(
                "c",
                "docs: add the notes\n\n- The section of \u26a0\ufe0f entries, and a \u26a0\ufe0f entry per change\n" +
                    "- \u26a0\ufe0f Fix the build"
            )
        val keys = doc("Press <kbd>\u2192</kbd> or <kbd>End</kbd> to accept, and <code>a \u2014 b</code> stays.")

        assertThat(found("no-emoji-in-messages", commit)).containsExactly(4)
        assertThat(found("no-typographic-characters", keys)).isEmpty()
    }
}
