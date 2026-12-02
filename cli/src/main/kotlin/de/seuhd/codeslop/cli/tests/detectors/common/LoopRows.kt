package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.statementEnd

internal object LoopRows {
    private val DECLARATIONS = arrayOf("const", "let", "var")

    /**
     * The characters of the values of the rows whose names the compared [values] of a check in the body of their loop
     * read, such as `reason` in `assert.ok(reason.test(sent.refusal))`.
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
        val destructures = tokens.isSymbol(pattern, "[") && close >= 0 && tokens.isWord(close + 1, "of")
        val rows = (if (destructures) rows(tokens, loop, close + 2) else null) ?: return emptyList()
        val names = tokens.arguments(pattern).map { if (it.first == it.last) tokens[it.first].text else "" }
        val body = body(tokens, tokens.partner(head))
        val read =
            body
                .filter {
                    tokens[it].kind == Token.Kind.WORD && !tokens.isSymbol(it - 1, ".") &&
                        tokens[it].start in values
                }.map { tokens[it].text }
                .toSet()
        val positions = names.indices.filter { names[it].isNotEmpty() && names[it] in read }
        return rows.flatMap { row ->
            positions.mapNotNull { position -> row.getOrNull(position) }.map {
                tokens[it.first].start until
                    tokens[it.last].end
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
        val declared =
            (loop - 1 downTo 1).firstOrNull { tokens.isWord(it, name) && tokens.isWord(it - 1, *DECLARATIONS) }
                ?: return null
        var index = declared + 1
        while (index < loop && !tokens.isSymbol(index, "=")) {
            index = if (tokens.partner(index) > index) tokens.partner(index) + 1 else index + 1
        }
        return (index + 1).takeIf { it < loop && tokens.isSymbol(it, "[") }
    }

    private fun body(
        tokens: Tokens,
        close: Int
    ): IntRange {
        val start = close + 1
        if (close < 0 || start >= tokens.size) return IntRange.EMPTY
        return start..(if (tokens.isSymbol(start, "{")) tokens.partner(start) else tokens.statementEnd(start))
    }
}
