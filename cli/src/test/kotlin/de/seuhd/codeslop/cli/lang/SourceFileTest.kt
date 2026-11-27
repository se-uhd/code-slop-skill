package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class SourceFileTest {
    private fun kotlin(text: String) = SourceFile("src/test/kotlin/ATest.kt", KotlinLanguage(), text)

    @ParameterizedTest(name = "offset {0} is on line {1}")
    @CsvSource("0, 1", "2, 1", "3, 2", "5, 2", "6, 3")
    fun `counts the line of an offset from 1`(
        offset: Int,
        line: Int
    ) {
        assertThat(kotlin("ab\ncd\nef").lineOf(offset)).isEqualTo(line)
    }

    @Test
    fun `gives the offset where a line starts`() {
        val file = kotlin("ab\ncd\nef")

        assertThat(listOf(1, 2, 3).map(file::startOf)).containsExactly(0, 3, 6)
    }

    @Test
    fun `splits the text and the code into lines`() {
        val file = kotlin("a // b\nc")

        assertThat(file.lines).containsExactly("a // b", "c")
        assertThat(file.codeLines).containsExactly("a     ", "c")
    }

    @Test
    fun `lists the comments that start on a line`() {
        val file = kotlin("a // x\nb /* y\nz */ // w\nc")

        assertThat(file.commentsOn(1)).containsExactly("// x")
        assertThat(file.commentsOn(2)).containsExactly("/* y\nz */")
        assertThat(file.commentsOn(3)).containsExactly("// w")
        assertThat(file.commentsOn(4)).isEmpty()
    }

    @Test
    fun `finds the bracket that closes a bracket and skips the brackets of strings and comments`() {
        val text = "f(a[b{c}], \")\") // )\n"
        val file = kotlin(text)

        assertThat(file.closing(1)).isEqualTo(14)
        assertThat(file.closing(3)).isEqualTo(8)
        assertThat(file.closing(5)).isEqualTo(7)
    }

    @Test
    fun `gives -1 for a bracket without its close or an offset without a bracket`() {
        val file = kotlin("f(a(b)")

        assertThat(listOf(1, 0, 6, -1).map(file::closing)).containsExactly(-1, -1, -1, -1)
    }

    @Test
    fun `records a comment from its opener to the end of its close`() {
        val file = kotlin("a /* b */ c")

        assertThat(file.comments.map { it.start to it.end }).containsExactly(2 to 9)
    }

    @Test
    fun `gives the offsets that a span covers`() {
        assertThat(Span(2, 5).range.toList()).containsExactly(2, 3, 4)
    }
}
