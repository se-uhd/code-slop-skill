package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExpressionsTest {
    private fun tokens(text: String): Tokens = SourceFile("x.kt", Languages.byId("kotlin")!!, text).tokens

    private fun literal(text: String): Boolean = tokens(text).let { Expressions.literal(it, it.indices) }

    private fun constant(text: String): Boolean = tokens(text).let { Expressions.constant(it, it.indices) }

    private fun trivial(text: String): Boolean = tokens(text).let { Expressions.trivial(it, it.indices) }

    @Test
    fun `a number with a minus sign is one literal, and a negated name, a negation, or a sum is none`() {
        val results = listOf("-1", "\"a\"", "null", "-x", "!true", "1 + 2").map(::literal)

        assertThat(results).containsExactly(true, true, true, false, false, false)
    }

    @Test
    fun `an empty range is no literal, also after the last token`() {
        val tokens = tokens("f(1)")

        val results = listOf(IntRange.EMPTY, tokens.size until tokens.size).map { Expressions.literal(tokens, it) }

        assertThat(results).containsExactly(false, false)
    }

    @Test
    fun `literals with operators are constant, and a name, a member, an array, or brackets alone are not`() {
        val results = listOf("(1 + 2) * 3", "2 > 1", "-1", "x + 1", "\"a\".length", "[1]", "()").map(::constant)

        assertThat(results).containsExactly(true, true, true, false, false, false, false)
    }

    @Test
    fun `a comparison of an expression with itself is trivial unless the expression calls a function`() {
        val results =
            listOf(
                "x == x",
                "a[i] != a[i]",
                "x.hashCode() == x.hashCode()",
                "x == y",
                "f() == f()",
                "x.size() == x.size()",
                "x"
            ).map(::trivial)

        assertThat(results).containsExactly(true, true, true, false, false, false, false)
    }

    @Test
    fun `grouping parentheses keep an expression pure, and a call after a name or a bracket does not`() {
        val results =
            listOf(
                "(x + 1) * 2 == (x + 1) * 2",
                "-(x) == -(x)",
                "!(a) == !(a)",
                "f(x) == f(x)",
                "a[0](x) == a[0](x)",
                "g()(x) == g()(x)",
                "f?.(x) == f?.(x)",
                "h!!(x) == h!!(x)",
                "c<T>(x) == c<T>(x)"
            ).map(::trivial)

        assertThat(results).containsExactly(true, true, true, false, false, false, false, false, false)
    }

    @Test
    fun `a parenthesis at the start of the compared expression groups it`() {
        val tokens = tokens("(x) == (x)")

        assertThat(Expressions.same(tokens, 0..2, 4..6)).isTrue()
    }

    @Test
    fun `a comparison of two literals is trivial through its constant value`() {
        assertThat(listOf("2 > 1", "1 + 1 == 2").map(::trivial)).containsExactly(true, true)
    }
}
