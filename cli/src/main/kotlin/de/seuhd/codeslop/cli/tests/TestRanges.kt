package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.qualified

/**
 * The tests of a test file, each as the range of its tokens: the outermost statements of [TestStatements] that are no
 * class and no group of tests, with the lines of annotations above them. An exemption comment above a test covers such
 * a statement, such as a test function of Go, Kotlin, Swift, or Python, a call of `it` inside `describe`, or a test of
 * Bats.
 */
class TestRanges(
    file: SourceFile
) {
    private val tokens = file.tokens
    private val statements = TestStatements(file)

    /** The ranges of the tokens of the tests, in their order. */
    val ranges: List<IntRange> by lazy { buildList { walk(0, tokens.size - 1, this) } }

    private fun walk(
        from: Int,
        to: Int,
        found: MutableList<IntRange>
    ) {
        var first = from
        while (first <= to) {
            val start = start(first, to)
            val last = minOf(statements.end(start), to)
            val members = if (statements.head(start)) statements.members(start, last) else null
            if (members == null) found += first..last else walk(members.first, members.last, found)
            first = last + 1
        }
    }

    private fun start(
        first: Int,
        to: Int
    ): Int {
        var index = first
        var next = annotated(index)
        while (next != null && next <= to) {
            index = next
            next = annotated(index)
        }
        return index
    }

    private fun annotated(index: Int): Int? {
        val line = tokens.line(index)
        var next = index
        while (tokens.isSymbol(next, "@") && tokens.line(next) == line) {
            val name = tokens.qualified(next + 1).lastOrNull() ?: next
            next = if (tokens.isSymbol(name + 1, "(")) tokens.partner(name + 1) + 1 else name + 1
            if (next <= name) return null
        }
        val opens = index == 0 || tokens.line(index - 1) != line
        return next.takeIf { opens && it > index && it < tokens.size && tokens.line(it) != line }
    }
}
