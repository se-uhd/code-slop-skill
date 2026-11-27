package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens

/** An annotation of a Kotlin file with its name as the imports resolve it, such as `org.junit.jupiter.api.Test`. */
internal data class Annotation(
    private val name: String,
    val at: Int,
    /** The index of the opening parenthesis of the arguments, or null. */
    val arguments: Int?,
    val end: Int
) {
    val simpleName: String get() = name.substringAfterLast('.')

    /** Whether the annotation is [simple] of a package that starts with one of [packages], or unqualified. */
    fun of(
        simple: Set<String>,
        vararg packages: String
    ): Boolean = simpleName in simple && ('.' !in name || packages.any { name.startsWith(it) })
}

/** The annotations, functions, and string arguments of Kotlin files. */
internal object Kotlin {
    private const val MAX_FUN_DISTANCE = 6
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

    fun annotations(file: SourceFile): List<Annotation> {
        val tokens = file.tokens
        return tokens.indices.filter { tokens.isSymbol(it, "@") }.mapNotNull { at -> annotation(file, at) }
    }

    private fun annotation(
        file: SourceFile,
        at: Int
    ): Annotation? {
        val tokens = file.tokens
        var index = at + 1
        if (tokens.isSymbol(index + 1, ":") && tokens.getOrNull(index)?.kind == Token.Kind.WORD) index += 2
        val segments = mutableListOf<String>()
        while (tokens.getOrNull(index)?.kind == Token.Kind.WORD && tokens.line(index) == tokens.line(at)) {
            segments += tokens[index].text
            if (!tokens.isSymbol(index + 1, ".")) break
            index += 2
        }
        if (segments.isEmpty()) return null
        val open = (index + 1).takeIf { tokens.isSymbol(it, "(") && tokens.line(it) == tokens.line(index) }
        val end = open?.let { tokens.partner(it) + 1 } ?: (index + 1)
        return Annotation(file.imports.resolve(segments.joinToString(".")), at, open, end)
    }

    /** The index of `fun` of the function that the annotation ending before [from] annotates, or null. */
    fun function(
        file: SourceFile,
        from: Int
    ): Int? {
        val tokens = file.tokens
        var index = from
        var function: Int? = null
        while (function == null && index in 0 until tokens.size) {
            when {
                tokens.isWord(index, "fun") -> function = index
                tokens.isSymbol(index, "@") -> index = annotation(file, index)?.end ?: -1
                tokens[index].kind == Token.Kind.WORD && tokens[index].text in MODIFIERS -> index++
                else -> index = -1
            }
        }
        return function
    }

    /** The string literal of the argument at [open], positional or named `value`, or null when it has none. */
    fun reason(
        tokens: Tokens,
        open: Int?
    ): String? {
        if (open == null) return null
        val arguments = tokens.arguments(open)
        val value =
            arguments
                .firstOrNull { tokens.isWord(it.first, "value") && tokens.isSymbol(it.first + 1, "=") }
                ?.let { (it.first + 2)..it.last }
                ?: arguments.firstOrNull { !tokens.isSymbol(it.first + 1, "=") }
        return value?.filter { tokens[it].kind == Token.Kind.STRING }?.joinToString("") { tokens[it].text }
    }

    /** Whether the expression that starts at [start] is the body of a function or what a `return` gives back. */
    fun returned(
        tokens: Tokens,
        start: Int
    ): Boolean {
        var index = start - 2
        while (index > 0 && !tokens.isSymbol(index, ")") && tokens.line(index) == tokens.line(start - 1)) index--
        val open = tokens.partner(index)
        val body =
            tokens.isSymbol(start - 1, "=") && tokens.isSymbol(index, ")") && open > 0 &&
                (1..MAX_FUN_DISTANCE).any { tokens.isWord(open - it, "fun") }
        return tokens.isWord(start - 1, "return") || body
    }
}
