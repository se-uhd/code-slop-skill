package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.statementEnd

internal object LoopRows {
    private val DECLARATIONS = arrayOf("const", "let", "var")

    /**
     * The character ranges of the row values in a loop such as `for (const [reason, sent] of rows)` that a compared
     * value of [values] in the loop body reads by name. In `assert.ok(reason.test(sent.refusal))`, `reason` is such a
     * name.
     */
    fun of(
        file: SourceFile,
        values: List<IntRange>
    ): List<IntRange> {
        val tokens = file.tokens
        val compared = Ranges(values)
        return tokens.indices
            .filter { tokens.isWord(it, "for") && tokens.isSymbol(it + 1, "(") }
            .flatMap { loop -> compared(tokens, loop, compared) }
    }

    private fun compared(
        tokens: Tokens,
        loop: Int,
        values: Ranges
    ): List<IntRange> {
        val head = loop + 1
        val pattern = if (tokens.isWord(head + 1, *DECLARATIONS)) head + 2 else head + 1
        val close = tokens.partner(pattern)
        val destructures = tokens.isSymbol(pattern, "[") && tokens.isWord(close + 1, "of")
        val rows = if (destructures) rows(tokens, loop, close + 2) else null
        val names = tokens.arguments(pattern).map { if (it.first == it.last) tokens[it.first].text else "" }
        val read =
            body(tokens, tokens.partner(head))
                .filter {
                    tokens[it].kind == Token.Kind.WORD && !tokens.isSymbol(it - 1, ".") &&
                        tokens[it].start in values
                }.map { tokens[it].text }
                .toSet()
        val positions = names.indices.filter { names[it] in read }
        return rows.orEmpty().flatMap { row ->
            positions.mapNotNull { position -> row.getOrNull(position) }.map {
                tokens[it.first].start until tokens[it.last].end
            }
        }
    }

    private fun rows(
        tokens: Tokens,
        loop: Int,
        iterable: Int
    ): List<List<IntRange>>? {
        val literal =
            when {
                tokens.isSymbol(iterable, "[") -> iterable
                tokens.isSymbol(iterable + 1, ")") -> declaration(tokens, loop, tokens[iterable].text)
                else -> null
            } ?: return null
        return tokens.arguments(literal).filter { tokens.isSymbol(it.first, "[") }.map { tokens.arguments(it.first) }
    }

    private fun declaration(
        tokens: Tokens,
        loop: Int,
        name: String
    ): Int? {
        val declared = (0 until loop).lastOrNull { tokens.isWord(it, *DECLARATIONS) && tokens.isWord(it + 1, name) }
        val assignment = declared?.let { (it + 2 until loop).firstOrNull { index -> tokens.isSymbol(index, "=") } }
        return assignment?.plus(1)?.takeIf { tokens.isSymbol(it, "[") }
    }

    private fun body(
        tokens: Tokens,
        close: Int
    ): IntRange {
        val start = close + 1
        return when {
            start >= tokens.size -> IntRange.EMPTY
            tokens.isSymbol(start, "{") -> start..tokens.partner(start)
            else -> start..tokens.statementEnd(start)
        }
    }
}
