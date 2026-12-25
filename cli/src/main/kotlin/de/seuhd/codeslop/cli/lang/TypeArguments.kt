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
    while (index in open until close) {
        when {
            isSymbol(index, ",") -> commas += index
            opensTypes(index) -> angles += commas.size
            closesTypes(index, close) -> angles.removeLastOrNull()?.let { commas.subList(it, commas.size).clear() }
        }
        index =
            if (this[index].kind == Token.Kind.SYMBOL && this[index].text in OPENING) partner(index) + 1 else index + 1
    }
    return commas
}

private fun Tokens.opensTypes(index: Int): Boolean {
    val name = this[index - 1].kind == Token.Kind.WORD && adjacent(index - 1)
    return file.language.typeArguments && isSymbol(index, "<") && !isSymbol(index + 1, "<") &&
        (name || isSymbol(index - 1, "(") || isSymbol(index - 1, ","))
}

private fun Tokens.closesTypes(
    index: Int,
    close: Int
): Boolean {
    val operand = this[index + 1].kind != Token.Kind.SYMBOL
    val spaced = !adjacent(index - 1) && !adjacent(index) && index + 1 != close
    return isSymbol(index, ">") && !spaced && !(adjacent(index) && operand)
}

private fun Tokens.adjacent(index: Int): Boolean = this[index].end == this[index + 1].start

private val OPENING = setOf("(", "[", "{")
