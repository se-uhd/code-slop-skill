package de.seuhd.codeslop.cli.writing

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Edge cases of [English]: the counts of function words and marked words, and the share of Latin letters. */
class EnglishTest {
    private fun reads(text: String): Boolean? = English.reads(listOf(text))

    @Test
    fun `two words of another language and more than of English make a text of another language`() {
        assertThat(reads("der und")).isFalse()
        assertThat(reads("der")).isNull()
        assertThat(reads("der und the a")).isTrue()
        assertThat(reads("der und die the a")).isFalse()
        assertThat(reads("les et")).isFalse()
        assertThat(reads("der und x y z")).isFalse()
    }

    @Test
    fun `two function words of English make a text of English, and fewer do not decide the language`() {
        assertThat(reads("the a")).isTrue()
        assertThat(reads("the")).isNull()
        assertThat(reads("the a and of x y z w")).isTrue()
        assertThat(reads("the a and of x")).isTrue()
    }

    @Test
    fun `a word with a marked letter and an elision count for another language`() {
        assertThat(reads("café naïve")).isFalse()
        assertThat(reads("the café")).isNull()
        assertThat(reads("s'appelle l'eau")).isFalse()
        assertThat(reads("it's the users' file")).isTrue()
    }

    @Test
    fun `a text with half of its letters in another script is still Latin, and with more it is not`() {
        assertThat(reads("ab 这是")).isNull()
        assertThat(reads("a 这是")).isFalse()
    }
}
