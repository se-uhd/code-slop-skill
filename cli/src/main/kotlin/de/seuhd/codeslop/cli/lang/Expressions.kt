package de.seuhd.codeslop.cli.lang

/** Tests on the expressions of a token stream, such as whether an assertion compares a value with itself. */
object Expressions {
    private val LITERAL_WORDS = setOf("true", "false", "null", "nil", "undefined")
    private val PURE_CALLS = setOf("toString", "hashCode")
    private val COMPARISONS = setOf("==", "!=", "===", "!==")
    private val BROAD = setOf("Exception", "RuntimeException", "Throwable", "Error")

    /** Whether [range] is one literal, such as `"x"`, `-1`, or `true`. */
    fun literal(
        tokens: Tokens,
        range: IntRange
    ): Boolean {
        val first = if (tokens.isSymbol(range.first, "-") && range.count() == 2) range.first + 1 else range.first
        val token = tokens.getOrNull(first) ?: return false
        return first == range.last &&
            (
                token.kind == Token.Kind.STRING || token.kind == Token.Kind.NUMBER ||
                    token.isWord(*LITERAL_WORDS.toTypedArray())
            )
    }

    /** Whether [range] holds only literals, operators, and parentheses, so that its value never changes. */
    fun constant(
        tokens: Tokens,
        range: IntRange
    ): Boolean =
        !range.isEmpty() &&
            range.all { index ->
                val token = tokens[index]
                when (token.kind) {
                    Token.Kind.WORD -> token.text in LITERAL_WORDS
                    Token.Kind.SYMBOL -> token.text !in setOf("{", "[", ".", "?.", "=", "++", "--")
                    else -> true
                }
            } && range.any { tokens[it].kind != Token.Kind.SYMBOL }

    /** Whether [a] and [b] are the same expression without calls that may return another value the second time. */
    fun same(
        tokens: Tokens,
        a: IntRange,
        b: IntRange
    ): Boolean = !a.isEmpty() && tokens.render(a) == tokens.render(b) && pure(tokens, a)

    /** Whether a comparison of [expected] and [actual] cannot fail: the same expression, or two literals. */
    fun pair(
        tokens: Tokens,
        expected: IntRange,
        actual: IntRange
    ): Boolean = same(tokens, expected, actual) || (literal(tokens, expected) && literal(tokens, actual))

    /** Whether [range] cannot change its value: a constant, or a comparison of an expression with itself. */
    fun trivial(
        tokens: Tokens,
        range: IntRange
    ): Boolean {
        val comparison = comparison(tokens, range)
        return constant(tokens, range) ||
            (comparison != null && same(tokens, range.first until comparison, (comparison + 1)..range.last))
    }

    private fun comparison(
        tokens: Tokens,
        range: IntRange
    ): Int? {
        var index = range.first
        var found: Int? = null
        while (found == null && index <= range.last) {
            if (tokens[index].kind == Token.Kind.SYMBOL && tokens[index].text in COMPARISONS) found = index
            index = if (tokens.partner(index) > index) tokens.partner(index) + 1 else index + 1
        }
        return found
    }

    /** Whether the type in [range] is a type so broad that it matches the wrong failure, such as `Exception`. */
    fun broad(
        tokens: Tokens,
        range: IntRange
    ): Boolean = simpleType(tokens.render(range).replace(" ", "")) in BROAD

    /** The type of `T::class`, `T::class.java`, or `T.class` at the start of [range], or null. */
    fun classLiteral(
        tokens: Tokens,
        range: IntRange
    ): IntRange? {
        val colons = range.firstOrNull { tokens.isSymbol(it, "::") } ?: return null
        return if (tokens.isWord(colons + 1, "class")) range.first until colons else null
    }

    /** [name] without the package that the language imports by default, such as `Exception` for `kotlin.Exception`. */
    fun simpleType(name: String): String {
        val trimmed = name.removeSuffix("?")
        val rest = DEFAULT_PACKAGES.firstOrNull { trimmed.startsWith(it) }?.let { trimmed.removePrefix(it) }
        return if (rest != null && rest.firstOrNull()?.isUpperCase() == true) rest else trimmed
    }

    private val DEFAULT_PACKAGES = listOf("java.lang.", "kotlin.")

    private fun pure(
        tokens: Tokens,
        range: IntRange
    ): Boolean =
        range.none { index ->
            val token = tokens[index]
            token.isSymbol("++") || token.isSymbol("--") || token.isSymbol("=") ||
                (
                    token.isSymbol("(") && called(tokens, index, range) &&
                        !(tokens.getOrNull(index - 1)?.text in PURE_CALLS && tokens.isSymbol(index + 1, ")"))
                )
        }

    private fun called(
        tokens: Tokens,
        open: Int,
        range: IntRange
    ): Boolean {
        val before = tokens.getOrNull(open - 1)?.takeIf { open > range.first } ?: return false
        return before.kind == Token.Kind.WORD || before.text in CALLED_AFTER
    }

    private val CALLED_AFTER = setOf(")", "]", ">", "?.", "!!")
}

/** Whether [range] is a value that is never null: a literal other than `null` or `nil`, or a string template. */
fun Tokens.neverNull(range: IntRange): Boolean =
    (Expressions.literal(this, range) && !isWord(range.first, "null", "nil")) || range in literals
