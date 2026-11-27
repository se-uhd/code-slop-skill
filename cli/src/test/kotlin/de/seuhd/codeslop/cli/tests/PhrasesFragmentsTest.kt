package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PhrasesFragmentsTest {
    @Test
    fun `splits a literal at its placeholders and escapes`() {
        val literal = "Hi \${user.name}, you have %d new {0} notes\\n in  %-5.2f days {} or \$count\nlater"

        assertThat(Phrases.fragments(literal))
            .containsExactly("Hi", ", you have", "new", "notes", "in", "days", "or", "later")
    }

    @Test
    fun `collapses whitespace and counts the words with a letter`() {
        assertThat(Phrases.normalize("  a \t b\n c  ")).isEqualTo("a b c")
        assertThat(Phrases.words("3 items, and 42 % more")).isEqualTo(3)
    }
}
