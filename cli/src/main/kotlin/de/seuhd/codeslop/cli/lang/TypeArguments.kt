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
        val last = lastAngle(index)
        val length = last - index + 1
        when {
            token.isSymbol(",") -> {
                commas += index
            }

            token.isSymbol("<") && length == 1 -> {
                angles += commas.size
            }

            token.isSymbol(">") && length <= angles.size -> {
                val size = angles[angles.size - length]
                repeat(length) { angles.removeLast() }
                if (!operand(last + 1)) commas.cut(size)
            }

            token.kind != Token.Kind.WORD && !typeSymbol(token) && !literalType(index) -> {
                angles.clear()
            }
        }
        index = if (token.kind == Token.Kind.SYMBOL && token.text in OPENING) partner(index) + 1 else last + 1
    }
    return commas
}

private fun Tokens.lastAngle(index: Int): Int {
    val text = this[index].text
    var last = index
    if (!isSymbol(index, "<") && !isSymbol(index, ">")) return last
    while (isSymbol(last + 1, text) && this[last].end == this[last + 1].start) last++
    return last
}

private fun Tokens.literalType(index: Int): Boolean =
    file.language.id == "typescript" && this[index].kind == Token.Kind.STRING &&
        this[index - 1].text in setOf("<", ",", "|") && this[index + 1].text in setOf(">", ",", "|")

private fun MutableList<Int>.cut(size: Int) = subList(size, this.size).clear()

private fun Tokens.operand(index: Int): Boolean {
    val token = this[index]
    val implicitMember = token.text == "." && this[index - 1].end < token.start
    return token.kind != Token.Kind.SYMBOL || token.text in OPERAND_STARTS || implicitMember
}

private fun typeSymbol(token: Token): Boolean = token.kind == Token.Kind.SYMBOL && token.text in TYPE_SYMBOLS

private val OPENING = setOf("(", "[", "{")
private val TYPE_SYMBOLS = OPENING + setOf(".", "?", "*", ":", "->", "=>", "&", "|")
private val OPERAND_STARTS = setOf("-", "+", "!", "&", "*", "~")
