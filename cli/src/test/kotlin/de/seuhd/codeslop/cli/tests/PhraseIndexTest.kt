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
            "x-ray of the cart",
            "the order is empty",
            "the order is new"
        )

    private val index = PhraseIndex(phrases.map(::Phrase))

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
                "nothing in common",
                "x: the order is empty",
                "does it exist",
                "not the user",
                "the order is"
            )

        val expected = texts.map { text -> phrases.any { Phrases.contains(text, it) || Phrases.contains(it, text) } }

        assertThat(texts.map(index::matches)).isEqualTo(expected).contains(true, false)
    }

    @Test
    fun `spells out a text that a phrase holds, or that a phrase with the values around it builds`() {
        val built =
            PhraseIndex(
                listOf(
                    Phrase("Set my times to", after = true),
                    Phrase("refused to review this email", before = true),
                    Phrase("the channel is archived"),
                    Phrase("you have new", before = true, after = true)
                )
            )
        val texts =
            listOf(
                "Set my times to 08:00-10:00",
                "Anthropic refused to review this email",
                "channel is archived",
                "a prompt while the channel is archived",
                "Undo: Set my times to 08:00",
                "Anthropic refused to review this email again",
                "Hi Ann, you have new mail"
            )

        assertThat(texts.map(built::spells)).containsExactly(true, true, true, false, false, false, true)
    }

    @Test
    fun `finds a phrase of one word and the text that holds it, as min-words 1 allows`() {
        val single = PhraseIndex(listOf(Phrase("timeout"), Phrase("the order is empty")))

        assertThat(listOf("timeout", "a timeout", "timeouts").map(single::matches)).containsExactly(true, true, false)
        assertThat(single.spells("timeout")).isTrue()
    }

    @Test
    fun `finds nothing without phrases or for a text without letters and digits`() {
        assertThat(PhraseIndex(emptyList()).matches("the user does not exist")).isFalse()
        assertThat(index.matches("... --- ...")).isFalse()
    }

    @Test
    fun `finds a value of the test next to an open end of a phrase, with at least three words of the phrases`() {
        val index =
            PhraseIndex(
                listOf(
                    Phrase("this run already sent", after = true, next = "files, the limit of the server"),
                    Phrase("files, the limit of the server", before = true),
                    Phrase("has no valid SSH signature of a key in", before = true, after = true),
                    Phrase("in Control Panel, make", after = true, next = "the default again"),
                    Phrase("the default again", before = true),
                    Phrase("the order is empty")
                ),
                minWords = 3
            )
        val texts =
            listOf(
                "already sent 10 files",
                "v1.2.0 has no valid SSH signature",
                "ERROR: v1.2.0 has no valid SSH signature",
                "make godbzN the default again",
                "Control Panel, make godbzN today",
                "sent 10 files",
                "v1.2.0 has no",
                "v1.2.0 has no valid",
                "already sent 10 bytes",
                "make godbzN files, the",
                "x the order is",
                "has no valid SSH signature yet"
            )

        assertThat(texts.map(index::crosses))
            .containsExactly(true, true, true, true, true, false, false, true, false, false, false, false)
    }
}
