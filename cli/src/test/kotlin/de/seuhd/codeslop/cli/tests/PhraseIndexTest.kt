package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PhraseIndexTest {
    private val phrases =
        listOf(
            "the user does not exist",
            "Überweisung ist fehlgeschlagen",
            "(see the docs)",
            "an order needs at least one item",
            "the user's cart is empty",
            "x-ray of the cart"
        )

    private val index = PhraseIndex(phrases)

    @Test
    fun `finds a text that holds a phrase or that a phrase holds, as a comparison with every phrase does`() {
        val texts =
            listOf(
                "Error: the user does not exist.",
                "user does not",
                "the user does not exist anymore",
                "die Überweisung ist fehlgeschlagen",
                "Überweisung ist",
                "read (see the docs) first",
                "see the docs",
                "an order needs at least one",
                "the user's cart",
                "an x-ray of the cart",
                "ray of the",
                "the users do not exist",
                "he user does not exist",
                "nothing in common"
            )

        val expected = texts.map { text -> phrases.any { Phrases.contains(text, it) || Phrases.contains(it, text) } }

        assertThat(texts.map(index::matches)).isEqualTo(expected).contains(true, false)
    }

    @Test
    fun `finds nothing without phrases or for a text without letters and digits`() {
        assertThat(PhraseIndex(emptyList()).matches("the user does not exist")).isFalse()
        assertThat(index.matches("... --- ...")).isFalse()
    }
}
