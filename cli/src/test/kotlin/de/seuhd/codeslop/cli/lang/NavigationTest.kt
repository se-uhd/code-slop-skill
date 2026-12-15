package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NavigationTest {
    private fun tokens(text: String) = SourceFile("x", Languages.byId("kotlin")!!, text).tokens

    @Test
    fun `pairs a bracket with its partner in either direction, also when the pairs nest`() {
        val tokens = tokens("f(a[b])")

        assertThat(listOf(1, 6, 3, 5).map { tokens.pair(it) }).containsExactly(1..6, 1..6, 3..5, 3..5)
    }

    @Test
    fun `does not find a pair for a word, for a bracket without a partner, or outside the stream`() {
        val tokens = tokens("(a]")

        assertThat(listOf(0, 1, 2, 3, -1).map { tokens.pair(it) }).containsOnlyNulls()
        assertThat(tokens("").pair(0)).isNull()
    }

    @Test
    fun `finds the tokens inside a pair of brackets, and none inside an empty or an open pair`() {
        val tokens = tokens("{ (a) } {} {")

        assertThat(
            listOf(0, 1, 5, 7).map { tokens.inside(it) }
        ).containsExactly(1..3, 2..2, IntRange.EMPTY, IntRange.EMPTY)
    }

    @Test
    fun `groups a pair of brackets from either end, and a token outside a pair alone`() {
        val tokens = tokens("a(b)c)")

        assertThat(listOf(0, 1, 3, 4, 5).map { tokens.group(it) }).containsExactly(0..0, 1..3, 1..3, 4..4, 5..5)
    }

    @Test
    fun `steps forward over each pair of brackets that opens on the way and out of the pair it starts in`() {
        val tokens = tokens("a((b)c)d")

        assertThat(tokens.forward(0).toList()).containsExactly(0, 1, 7)
        assertThat(tokens.forward(3).toList()).containsExactly(3, 4, 5, 6, 7)
        assertThat(tokens.forward(7).toList()).containsExactly(7)
    }

    @Test
    fun `steps backward over each pair of brackets that closes on the way and out of the pair it starts in`() {
        val tokens = tokens("a((b)c)d")

        assertThat(tokens.backward(7).toList()).containsExactly(7, 6, 0)
        assertThat(tokens.backward(5).toList()).containsExactly(5, 4, 1, 0)
        assertThat(tokens.backward(0).toList()).containsExactly(0)
    }

    @Test
    fun `steps over a bracket without a partner as one token`() {
        assertThat(tokens("a(b").forward(0).toList()).containsExactly(0, 1, 2)
        assertThat(tokens("a)b").backward(2).toList()).containsExactly(2, 1, 0)
    }

    @Test
    fun `steps nowhere from outside the stream or in an empty stream`() {
        val tokens = tokens("a b")

        assertThat(listOf(-1, 2).flatMap { (tokens.forward(it) + tokens.backward(it)).toList() }).isEmpty()
        assertThat((tokens("").forward(0) + tokens("").backward(0)).toList()).isEmpty()
    }

    @Test
    fun `finds the innermost bracket that is open, past the pairs that close before`() {
        val tokens = tokens("f(a, g(b), [c])")

        assertThat(listOf(10, 6, 5, 4, 12).map { tokens.enclosing(it) }).containsExactly(9, 5, 1, 1, 1)
    }

    @Test
    fun `does not find an enclosing bracket at the first token, after the last pair, or in an empty stream`() {
        val tokens = tokens("f(a) b")

        assertThat(listOf(0, 1, 4, 5, 6).map { tokens.enclosing(it) }).containsOnlyNulls()
        assertThat(tokens("").enclosing(0)).isNull()
    }

    @Test
    fun `counts a bracket without a partner as open, and stops at a closing bracket without a partner`() {
        val tokens = tokens("(a] b")

        assertThat(listOf(1, 2, 3).map { tokens.enclosing(it) }).containsExactly(0, 0, null)
    }

    @Test
    fun `finds the same enclosing bracket as a walk back over the pairs, for any brackets`() {
        val texts = listOf("a(b[c]d{e(f)g}h)i", "(a] b) c", "{ a ( b } c ) d", "]a(b", "((a)", "a)b(c]d}e{f", "[(])")

        for (text in texts) {
            val tokens = tokens(text)
            val walked = (0..tokens.size + 1).map { walk(tokens, it) }

            assertThat((0..tokens.size + 1).map { tokens.enclosing(it) }).describedAs(text).isEqualTo(walked)
        }
    }

    private fun walk(
        tokens: Tokens,
        index: Int
    ): Int? =
        tokens
            .backward(index - 1)
            .firstOrNull { tokens[it].text in OPEN || (tokens[it].text in CLOSE && tokens.pair(it) == null) }
            ?.takeIf { tokens[it].text in OPEN }

    private companion object {
        val OPEN = setOf("(", "[", "{")
        val CLOSE = setOf(")", "]", "}")
    }

    @Test
    fun `lists the enclosing brackets from the innermost outward`() {
        val tokens = tokens("{ f([a]) }")

        assertThat(tokens.enclosings(4).toList()).containsExactly(3, 2, 0)
        assertThat(tokens.enclosings(0).toList()).isEmpty()
    }

    @Test
    fun `finds the first index after an index that matches, without the index itself`() {
        val tokens = tokens("a(b)(c")
        val open = { index: Int -> tokens.isSymbol(index, "(") }

        assertThat(listOf(-1, 0, 1, 4, 5).map { tokens.firstAfter(it, open) }).containsExactly(1, 1, 4, null, null)
        assertThat(tokens("").firstAfter(-1) { true }).isNull()
    }

    @Test
    fun `finds the last index before an index that matches, without the index itself`() {
        val tokens = tokens("a(b)(c")
        val open = { index: Int -> tokens.isSymbol(index, "(") }

        assertThat(listOf(9, 6, 5, 4, 1, 0).map { tokens.lastBefore(it, open) }).containsExactly(4, 4, 4, 1, null, null)
        assertThat(tokens("").lastBefore(1) { true }).isNull()
    }

    @Test
    fun `reads the text of a word, and nothing for a symbol, a string, a number, or outside the stream`() {
        val tokens = tokens("a ( \"s\" 1")

        assertThat(listOf(0, 1, 2, 3, 4, -1).map { tokens.word(it) }).containsExactly("a", null, null, null, null, null)
    }

    @Test
    fun `lists the words of a name with dots, and stops before a dot without a word after it`() {
        val tokens = tokens("a.b.c(d). e")

        assertThat(listOf(0, 2, 4, 6).map { tokens.qualified(it) })
            .containsExactly(listOf(0, 2, 4), listOf(2, 4), listOf(4), listOf(6))
        assertThat(tokens("x.\"y\"").qualified(0)).containsExactly(0)
    }

    @Test
    fun `does not list words of a name that does not start at a word`() {
        val tokens = tokens("(a).b")

        assertThat(listOf(-1, 0, 3, 5).map { tokens.qualified(it) }).allSatisfy { assertThat(it).isEmpty() }
        assertThat(tokens("").qualified(0)).isEmpty()
    }
}
