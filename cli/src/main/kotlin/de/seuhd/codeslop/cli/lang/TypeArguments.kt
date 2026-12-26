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
    var index = open + 1
    while (index in open until close) {
        if (isSymbol(index, ",")) commas += index
        val nested = this[index].kind == Token.Kind.SYMBOL && this[index].text in OPENING
        index = if (nested) partner(index) + 1 else maxOf(angles[index], index) + 1
    }
    return commas
}

internal fun Tokens.pairAngles(): IntArray {
    val ends = IntArray(size)
    val open = ArrayDeque<Int>()
    for (index in indices.filter { this[it].kind == Token.Kind.SYMBOL }) {
        val last = open.lastOrNull()?.takeIf { it != BARRIER }
        when {
            this[index].text in OPENING -> {
                open += BARRIER
            }

            this[index].text in ENDS -> {
                while (open.isNotEmpty() && open.last() != BARRIER) open.removeLast()
                if (this[index].text in CLOSING) open.removeLastOrNull()
            }

            opensTypes(index) -> {
                open += index
            }

            last != null && closesTypes(last, index) -> {
                ends[open.removeLast()] = index
            }
        }
    }
    return ends
}

private fun Tokens.opensTypes(index: Int): Boolean =
    file.language.typeArguments && index > 0 && isSymbol(index, "<") && !isSymbol(index + 1, "<") &&
        (startsType(index) || (endsCallee(index - 1) && adjacent(index - 1)))

private fun Tokens.endsCallee(index: Int): Boolean =
    this[index].kind == Token.Kind.WORD || (file.language.typeArgumentWords != null && this[index].text in ENDS_CALLEE)

private fun Tokens.startsType(index: Int): Boolean {
    val words = file.language.typeArgumentWords ?: return false
    val before = this[index - 1]
    return (before.kind == Token.Kind.SYMBOL && before.text !in BEFORE_OPERATOR) ||
        (before.kind == Token.Kind.WORD && before.text in words && isKeyword(index - 1) && !isBlankAfter(index))
}

private fun Tokens.isKeyword(index: Int): Boolean = Chain.starts(this, index) && !isSymbol(index - 1, "#")

private fun Tokens.isBlankAfter(index: Int): Boolean = file.text.getOrElse(this[index].end) { ' ' } == ' '

private fun Tokens.closesTypes(
    open: Int,
    index: Int
): Boolean = isSymbol(index, ">") && (startsType(open) || !adjacentOperand(index))

private fun Tokens.adjacentOperand(index: Int): Boolean =
    index + 1 < size && adjacent(index) && this[index + 1].kind != Token.Kind.SYMBOL &&
        file.text[this[index + 1].start] != '`'

private fun Tokens.adjacent(index: Int): Boolean = this[index].end == this[index + 1].start

private val OPENING = setOf("(", "[", "{")
private val CLOSING = setOf(")", "]", "}")
private val BEFORE_OPERATOR = CLOSING + setOf("!", "++", "--", "<", ">")
private val ENDS_CALLEE = setOf("!", ")", "]")
private val ENDS = CLOSING + setOf(";", "&&", "||")
private const val BARRIER = -2
