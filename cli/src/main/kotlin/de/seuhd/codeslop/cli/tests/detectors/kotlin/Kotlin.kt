package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.lastBefore
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.typeArgumentsStart
import de.seuhd.codeslop.cli.lang.word

internal data class Annotation(
    private val name: String,
    val at: Int,
    val arguments: Int?,
    val end: Int
) {
    val simpleName: String get() = name.substringAfterLast('.')

    fun of(
        simple: Set<String>,
        vararg packages: String
    ): Boolean = simpleName in simple && ('.' !in name || packages.any { name.startsWith(it) })
}

internal object Kotlin {
    // External: https://kotlinlang.org/spec/syntax-and-grammar.html#grammar-rule-functionDeclaration a receiver type
    // ends with a dot before the name of the function, and a nullable one with `?.`, which the lexer reads as one token
    private val RECEIVER_SYMBOLS = listOf(".", "?.", "?")

    private val MODIFIERS =
        setOf(
            "public",
            "internal",
            "private",
            "protected",
            "open",
            "override",
            "suspend",
            "inline",
            "final",
            "abstract",
            "operator",
            "infix",
            "tailrec",
            "external"
        )

    /** The annotations in [file], including each annotation of a bracketed group such as `@[Test Tag("x")]`. */
    fun annotations(file: SourceFile): List<Annotation> {
        val tokens = file.tokens
        return tokens.indices.filter { tokens.isSymbol(it, "@") }.flatMap { at -> annotationsAt(file, at) }
    }

    private fun annotationsAt(
        file: SourceFile,
        at: Int
    ): List<Annotation> {
        val tokens = file.tokens
        val target = if (tokens.isSymbol(at + 2, ":") && tokens.word(at + 1) != null) at + 2 else at
        val open = (target + 1).takeIf { tokens.isSymbol(it, "[") && tokens.partner(it) > it }
        if (open == null) return listOfNotNull(annotation(file, at, target + 1, tokens.line(at)))
        val close = tokens.partner(open)
        val found = mutableListOf<Annotation>()
        var index = open + 1
        while (index < close) {
            val annotation = annotation(file, at, index, tokens.line(index)) ?: break
            found += annotation.copy(end = close + 1)
            index = annotation.end
        }
        return found
    }

    private fun annotation(
        file: SourceFile,
        at: Int,
        start: Int,
        line: Int
    ): Annotation? {
        val tokens = file.tokens
        var index = start
        val segments = mutableListOf<String>()
        while (tokens.word(index) != null && tokens.line(index) == line) {
            segments += tokens[index].text
            if (!tokens.isSymbol(index + 1, ".")) break
            index += 2
        }
        if (segments.isEmpty()) return null
        val open = (index + 1).takeIf { tokens.isSymbol(it, "(") && tokens.line(it) == tokens.line(index) }
        val end = open?.let { tokens.partner(it) + 1 } ?: (index + 1)
        return Annotation(file.imports.resolve(segments.joinToString(".")), at, open, end)
    }

    /** The index of the `fun` that the annotations and modifiers from [from] belong to, or null. */
    fun function(
        file: SourceFile,
        from: Int
    ): Int? = declaration(file, from)?.takeIf { file.tokens.isWord(it, "fun") }

    /** The index of the first token from [from] that is neither an annotation nor a function modifier, or null. */
    fun declaration(
        file: SourceFile,
        from: Int
    ): Int? {
        val tokens = file.tokens
        return generateSequence(from) { index ->
            when {
                tokens.isSymbol(index, "@") -> annotationsAt(file, index).lastOrNull()?.end
                tokens.word(index) in MODIFIERS -> index + 1
                else -> null
            }
        }.takeWhile { it in tokens.indices }
            .lastOrNull()
    }

    /** Whether the modifiers from [from] up to the declaration at [declaration] include [modifier]. */
    fun modified(
        tokens: Tokens,
        from: Int,
        declaration: Int,
        modifier: String
    ): Boolean = (from until declaration).any { tokens.isWord(it, modifier) }

    fun reason(
        tokens: Tokens,
        open: Int
    ): String? {
        val arguments = tokens.arguments(open)
        val value =
            arguments
                .firstOrNull { tokens.isWord(it.first, "value") && tokens.isSymbol(it.first + 1, "=") }
                ?.let { (it.first + 2)..it.last }
                ?: arguments.firstOrNull { !tokens.isSymbol(it.first + 1, "=") }
        return value?.let { tokens.literals.among(it) }?.joinToString("") { tokens.literals.text(it) }
    }

    /** The argument [range] without the name of a named argument, such as `x` in `actual = x`. */
    fun value(
        tokens: Tokens,
        range: IntRange
    ): IntRange =
        if (tokens.word(range.first) != null && tokens.isSymbol(range.first + 1, "=") && range.count() > 2) {
            (range.first + 2)..range.last
        } else {
            range
        }

    fun returned(
        tokens: Tokens,
        start: Int
    ): Boolean {
        val close =
            tokens.lastBefore(
                start - 1
            ) { tokens.isSymbol(it, ")") || tokens.line(it) != tokens.line(start - 1) }
        val open = close?.takeIf { tokens.isSymbol(it, ")") }?.let { tokens.pair(it)?.first }
        val body =
            tokens.isSymbol(start - 1, "=") && open != null &&
                declaresFunction(tokens, open)
        return tokens.isWord(start - 1, "return") || body
    }

    /**
     * Whether the parameter list that opens at [open] belongs to a function head on its line: `fun`, then type
     * parameters, a receiver type that may be nullable, and the name, such as `fun <T> List<T>?.second(`.
     */
    fun declaresFunction(
        tokens: Tokens,
        open: Int
    ): Boolean {
        val line = tokens.line(open)
        val start =
            generateSequence(open - 1) { index -> headStep(tokens, index) }
                .takeWhile { it >= 0 && tokens.line(it) == line }
                .firstOrNull { tokens.isWord(it, "fun") || headStep(tokens, it) == null }
        return start != null && tokens.isWord(start, "fun")
    }

    private fun headStep(
        tokens: Tokens,
        index: Int
    ): Int? =
        when {
            tokens.isWord(index, "fun") -> null
            tokens.word(index) != null || RECEIVER_SYMBOLS.any { tokens.isSymbol(index, it) } -> index - 1
            tokens[index].text.all { it == '>' } -> tokens.typeArgumentsStart(index)?.minus(1)
            else -> null
        }
}
