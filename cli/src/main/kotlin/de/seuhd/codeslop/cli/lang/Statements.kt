package de.seuhd.codeslop.cli.lang

private val CONTINUING_ENDS =
    setOf(
        "=",
        "==",
        "!=",
        "===",
        "!==",
        "<=",
        ">=",
        "&&",
        "||",
        "+",
        "-",
        "/",
        "%",
        "|",
        "?:",
        ".",
        "?.",
        ",",
        "->",
        "=>",
        "+=",
        "-=",
        "*=",
        "/=",
        ":=",
        "..",
        "::",
        "\\"
    )
private val CONTINUING_STARTS = setOf(".", "?.", "?:", "&&", "||", "==", "!=", "===", "!==", "?", ":")
private val OPEN_LINES = setOf("(", "[")

/**
 * Whether the statement goes on from the token at [before] to the token at [after]. A line break between them ends the
 * statement when no parenthesis or bracket is open. The line must also end with no operator that needs a right
 * operand, such as `==` or `\` of Python, and the next line must start with no operator that continues it, such as `.`.
 */
fun Tokens.continues(
    before: Int,
    after: Int
): Boolean {
    val open = enclosing(after)?.let { this[it].text }
    val end = this[before].takeIf { it.kind == Token.Kind.SYMBOL }?.text
    val start = this[after].takeIf { it.kind == Token.Kind.SYMBOL }?.text
    return line(before) == line(after) || open in OPEN_LINES || end in CONTINUING_ENDS || start in CONTINUING_STARTS
}

/**
 * The index of the last token of the statement that starts at [start], at most [limit]. The statement ends before `;`,
 * or at a line break where it does not [continues]. A pair of brackets is one step, so that the statement keeps a
 * block or a lambda that it opens, and `} else {` on one line continues it.
 */
fun Tokens.statementEnd(
    start: Int,
    limit: Int = size - 1
): Int {
    var end = minOf(group(start).last, limit)
    while (end < limit && !isSymbol(end + 1, ";") && continues(end, end + 1)) end = minOf(group(end + 1).last, limit)
    return end
}

/**
 * The indices of the statement that holds the token at [index], from the outermost parenthesis or bracket around the
 * token inside its block back to the first token of the statement. A pair of brackets is one step, and the statement
 * starts after `;`, after an opening bracket, or at a line break where it does not [continues].
 */
fun Tokens.statementBefore(index: Int): Sequence<Int> {
    val from = enclosings(index).takeWhile { !isSymbol(it, "{") }.lastOrNull() ?: index
    return generateSequence(from.takeIf { it in indices }) { current ->
        val previous = current - 1
        group(previous).first.takeIf { previous >= 0 && !boundary(previous, current) }
    }
}

private val OPENINGS = setOf("(", "[", "{")

private fun Tokens.boundary(
    previous: Int,
    current: Int
): Boolean =
    isSymbol(previous, ";") || (this[previous].kind == Token.Kind.SYMBOL && this[previous].text in OPENINGS) ||
        !continues(previous, current)

/**
 * The spans among [strings] of the string literals that are statements of their own, such as the docstrings of Python.
 * No bracket is open around such a literal, and a statement ends before it and after it. A prefix such as `r` belongs
 * to the literal.
 */
fun Tokens.documentation(strings: List<Span>): Set<Span> =
    indices
        .asSequence()
        .filter { this[it].kind == Token.Kind.STRING && literals.of(it).first == it }
        .map { literals.of(it) }
        .filter { alone(it) }
        .flatMap { range -> strings.filter { it.start >= this[range.first].start && it.end <= this[range.last].end } }
        .toSet()

private fun Tokens.alone(literal: IntRange): Boolean {
    val prefix = literal.first - 1
    val start = if (word(prefix) != null && this[prefix].end == this[literal.first].start) prefix else literal.first
    val after = literal.last + 1
    val opens = start == 0 || isSymbol(start - 1, ";") || !continues(start - 1, start)
    val closes = after == size || isSymbol(after, ";") || !continues(literal.last, after)
    return enclosing(start) == null && opens && closes
}
