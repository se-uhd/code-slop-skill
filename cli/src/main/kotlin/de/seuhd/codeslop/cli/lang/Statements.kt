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
