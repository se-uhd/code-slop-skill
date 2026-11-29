package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Quotations in single and typographic quotes, whose words the writing rules keep while W1 still finds the typographic
 * marks, and passages in another language than English, which the rules of English words leave alone.
 */
class OtherQuotesTest {
    private val rules = WritingRule.of(Catalog.bundled).associateBy { it.id }

    private fun found(
        id: String,
        passages: List<Passage>
    ): List<Int> = Writing(listOf(rules.getValue(id))).findings(passages, Detection.entries.toSet()).map { it.line }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    @Test
    fun `a quotation in single quotes keeps its words, and an apostrophe opens no quotation`() {
        val quoted =
            doc(
                "The lecturer says 'But under the hood, actually, it's the same.' and goes on.\n\n" +
                    "A student asks 'is it under the\nhood the same?' in the break.\n\n" +
                    "It's the '90s cache, and it works under the hood for the users' files."
            )

        assertThat(found("W22", quoted)).containsExactly(6)
    }

    @Test
    fun `a quotation in typographic quotes keeps its words, and W1 still finds its marks`() {
        val quoted =
            doc(
                "The tool prints “under the hood” at the end.\n\n" +
                    "The tool prints „under the hood“ and «under the hood» here.\n\n" +
                    "The manual says ‘under the\nhood’ twice."
            )

        assertThat(found("W22", quoted)).isEmpty()
        assertThat(found("W1", quoted)).containsExactly(1, 1, 3, 3, 3, 3, 5, 6)
    }

    @Test
    fun `a passage in another language keeps its words and its typography`() {
        val other =
            doc(
                "Gibt es Weisheiten dazu, wie man elegant rausfindet, was zusammengehört? Das ist ja eine " +
                    "„gute“ Frage.\n\n" +
                    "Les coupes sont « élégantes », et elles ne sont pas visibles " +
                    "pour les étudiants.\n\n" +
                    "这是一个“优雅”的方案。"
            )
        val english = doc("The design is elegant, and the cut von Neumann made is seamless — a der Spiegel joke.")

        assertThat(found("W1", other) + found("W9", other)).isEmpty()
        assertThat(found("W1", english) + found("W9", english)).containsExactly(1, 1, 1)
    }
}
