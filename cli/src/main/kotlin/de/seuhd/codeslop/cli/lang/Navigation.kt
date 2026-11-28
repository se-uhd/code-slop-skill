package de.seuhd.codeslop.cli.lang

private val OPENING = setOf("(", "[", "{")
private val CLOSING = setOf(")", "]", "}")

/** The range from the bracket at [index] to its partner, or null when the token is no bracket with a partner. */
fun Tokens.pair(index: Int): IntRange? {
    val other = partner(index)
    return if (other < 0) null else minOf(index, other)..maxOf(index, other)
}

/** The tokens between the opening bracket at [open] and its partner, empty when it has none. */
fun Tokens.inside(open: Int): IntRange = (open + 1) until partner(open)

/** The token at [index] with the pair of brackets that it opens or closes, or the token alone outside a pair. */
fun Tokens.group(index: Int): IntRange = pair(index) ?: index..index

/** The indices from [from] to the last token, where a pair of brackets that opens on the way counts as one step. */
fun Tokens.forward(from: Int): Sequence<Int> =
    generateSequence(from.takeIf { it in indices }) { index -> (group(index).last + 1).takeIf { it < size } }

/** The indices from [from] back to the first token, where a pair of brackets that closes on the way is one step. */
fun Tokens.backward(from: Int): Sequence<Int> =
    generateSequence(from.takeIf { it in indices }) { index -> (group(index).first - 1).takeIf { it >= 0 } }

/**
 * The index of the innermost bracket that is open before the token at [index], or null when none is. It is also null
 * when a closing bracket without a partner comes first, so that the brackets before it are unknown.
 */
fun Tokens.enclosing(index: Int): Int? =
    backward(index - 1)
        .firstOrNull {
            this[it].kind == Token.Kind.SYMBOL &&
                (this[it].text in OPENING || (this[it].text in CLOSING && pair(it) == null))
        }?.takeIf { this[it].text in OPENING }

/** The brackets that are open before the token at [index], from the innermost outward, as [enclosing] finds them. */
fun Tokens.enclosings(index: Int): Sequence<Int> = generateSequence(enclosing(index)) { enclosing(it) }

/** The first index after [index] that matches [predicate], or null. */
fun Tokens.firstAfter(
    index: Int,
    predicate: (Int) -> Boolean
): Int? = ((index + 1) until size).firstOrNull(predicate)

/** The last index before [index] that matches [predicate], or null. */
fun Tokens.lastBefore(
    index: Int,
    predicate: (Int) -> Boolean
): Int? = (minOf(index, size) - 1 downTo 0).firstOrNull(predicate)

/** The text of the word at [index], or null when no word is there. */
fun Tokens.word(index: Int): String? = getOrNull(index)?.takeIf { it.kind == Token.Kind.WORD }?.text

/** The indices of the words of the name with dots that starts at [start], such as the three words of `a.b.c`. */
fun Tokens.qualified(start: Int): List<Int> =
    generateSequence(start.takeIf { word(it) != null }) { last ->
        (last + 2).takeIf { isSymbol(last + 1, ".") && word(it) != null }
    }.toList()
