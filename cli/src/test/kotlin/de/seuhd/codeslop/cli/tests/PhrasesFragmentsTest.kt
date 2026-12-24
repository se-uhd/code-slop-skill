package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.time.Duration
import java.util.concurrent.TimeUnit

class PhrasesFragmentsTest {
    private fun phrases(
        path: String,
        text: String
    ): List<Phrase> = Phrases.of(SourceFile(path, Languages.of(path) { text }!!, text))

    @Test
    fun `splits a literal at its placeholders and escapes, and opens each phrase on the side of a placeholder`() {
        val literal = $$"Hi ${user.name}, you have %d new {0} notes\\n in  %-5.2f days {} or $n"

        val found = phrases("a.go", "package a\n\nvar a = \"$literal\"\n")

        assertThat(found.map { it.text }).containsExactly("Hi", ", you have", "new", "notes", "in", "days", "or")
        assertThat(found.map { it.before to it.after }).containsExactly(false to true, *Array(6) { true to true })
    }

    @Test
    fun `opens a phrase where a plus or an interpolation adds a value, and closes a literal of its own`() {
        val go =
            "package a\n\nfunc b(s string) string {\n\tlog(\"the channel is archived\")\n" +
                "\treturn \"Set my times to \" + s\n}\n"
        val kotlin =
            $$"fun b(name: String) = \"$name refused to review this email\"\n" +
                "val c = x + \"the order is empty\"\n"

        assertThat(phrases("a.go", go))
            .containsExactly(Phrase("the channel is archived"), Phrase("Set my times to", after = true))
        assertThat(phrases("src/main/kotlin/B.kt", kotlin)).containsExactly(
            Phrase("refused to review this email", before = true),
            Phrase("the order is empty", before = true)
        )
    }

    @Test
    fun `collapses whitespace and counts the words with a letter`() {
        assertThat(Phrases.normalize("  a \t b\n c  ")).isEqualTo("a b c")
        assertThat(Phrases.words("3 items, and 42 % more")).isEqualTo(3)
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `counts the words after a run of 2,000,000 digits in linear time`() {
        val text = "1".repeat(LONG) + " limit"

        val (words, work) = withCpuTime { Phrases.words(text) }

        assertThat(words).isEqualTo(1)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `splits a value at a placeholder after 2,000,000 characters of interpolations that never close`() {
        val value = $$"${".repeat(LONG / 2) + " the limit %d is near"

        val (phrases, work) = withCpuTime { Phrases.ofValue(value) }

        assertThat(phrases.map { it.text.takeLast(TAIL) }).containsExactly("{ the limit", "is near")
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `links each phrase of a template to the phrase after its value, and closes the last one`() {
        val kotlin = $$"val a = \"Hello $name, welcome to $place\"\nval b = \"sent %d files, the limit\"\n"

        assertThat(phrases("src/main/kotlin/A.kt", kotlin)).containsExactly(
            Phrase("Hello", after = true, next = ", welcome to"),
            Phrase(", welcome to", before = true, after = true),
            Phrase("sent", after = true, next = "files, the limit"),
            Phrase("files, the limit", before = true)
        )
    }

    private companion object {
        const val LINEAR_SECONDS = 10L
        const val LONG = 2_000_000
        const val TAIL = 11
    }
}
