package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PhrasesTest {
    @Test
    fun `finds a part only between word boundaries`() {
        val text = "the user 7 does not exist."

        val found =
            listOf("does not exist.", "user 7", "the user", "he user", "does not exis", "not exist.", "missing").map {
                Phrases.contains(text, it)
            }

        assertThat(found).containsExactly(true, true, true, false, false, true, false)
    }

    @Test
    fun `finds a later occurrence when the first one is inside a word`() {
        // code-slop: allow fragile-test the test supplies the text
        assertThat(Phrases.contains("bread and read more", "read")).isTrue()
    }
}
