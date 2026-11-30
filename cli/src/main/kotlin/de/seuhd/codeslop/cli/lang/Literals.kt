package de.seuhd.codeslop.cli.lang

/**
 * The string literals of the tokens of a file, each as the range of its tokens. A plain literal is one string token,
 * and a template spans the tokens from its first literal part to its last, with the code of its interpolations.
 * [templates] gives the tokens and the text of the template of each of its parts by the index of the part.
 */
class Literals(
    private val tokens: Tokens,
    private val templates: Map<Int, Pair<IntRange, Span>>
) {
    /** The tokens of the string literal of the string token at [index]. */
    fun of(index: Int): IntRange = templates[index]?.first ?: index..index

    /** Whether [range] is one string literal, such as an argument that is a string or a template. */
    operator fun contains(range: IntRange): Boolean =
        tokens.getOrNull(range.first)?.kind == Token.Kind.STRING && of(range.first) == range

    /** The text of the string literal [literal] as written, such as `a ${x} b` of a template. */
    fun text(literal: IntRange): String =
        templates[literal.first]?.second?.let { tokens.file.text.substring(it.range) } ?: tokens[literal.first].text

    /** The literals of the string tokens among [indices], each once, without one in an interpolation of another. */
    fun among(indices: Iterable<Int>): List<IntRange> {
        val found = mutableListOf<IntRange>()
        for (index in indices.filter { tokens[it].kind == Token.Kind.STRING }.sorted()) {
            if (found.lastOrNull()?.let { index in it } != true) found += of(index)
        }
        return found
    }
}
