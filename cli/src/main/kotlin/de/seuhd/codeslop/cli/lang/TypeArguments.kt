package de.seuhd.codeslop.cli.lang

/**
 * The index of the `<` that opens the type arguments whose last `>` is the token at [close], or null when the token
 * closes no type arguments. A token such as `>>` closes two levels.
 */
fun Tokens.typeArgumentsStart(close: Int): Int? {
    var depth = 0
    for (index in close downTo 0) {
        val text = getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text ?: continue
        if (text.all { it == '>' }) depth += text.length
        if (text.all { it == '<' }) depth -= text.length
        if (depth <= 0) return index.takeIf { depth == 0 && text.all { it == '<' } }
    }
    return null
}

internal fun Tokens.commas(
    open: Int,
    close: Int
): List<Int> {
    val commas = mutableListOf<Int>()
    val angles = ArrayDeque<Int>()
    var index = open + 1
    while (index in open + 1 until close) {
        val token = this[index]
        when {
            token.isSymbol(",") -> commas += index
            token.isSymbol("<") -> angles += commas.size
            token.isSymbol(">") -> angles.removeLastOrNull()?.let { if (!operand(index + 1)) commas.cut(it) }
            token.kind != Token.Kind.WORD && !typeSymbol(token) -> angles.clear()
        }
        index = if (token.kind == Token.Kind.SYMBOL && token.text in OPENING) partner(index) + 1 else index + 1
    }
    return commas
}

private fun MutableList<Int>.cut(size: Int) = subList(size, this.size).clear()

private fun Tokens.operand(index: Int): Boolean =
    this[index].let { it.kind != Token.Kind.SYMBOL || it.text in OPERAND_STARTS }

private fun typeSymbol(token: Token): Boolean = token.kind == Token.Kind.SYMBOL && token.text in TYPE_SYMBOLS

private val OPENING = setOf("(", "[", "{")
private val TYPE_SYMBOLS = OPENING + setOf(".", "?", "*", ":", "->", "&", "|")
private val OPERAND_STARTS = setOf("-", "+", "!", "&", "*")
