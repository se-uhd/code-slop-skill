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
