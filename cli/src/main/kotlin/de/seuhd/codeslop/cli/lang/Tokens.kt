package de.seuhd.codeslop.cli.lang

/**
 * A token of the code of a source file. The [text] of a string literal is its content without the quotes, and a name in
 * backticks that is no string literal, such as a Kotlin test name, is a word without the backticks.
 */
data class Token(
    val kind: Kind,
    val start: Int,
    val end: Int,
    val text: String
) {
    enum class Kind { WORD, NUMBER, STRING, SYMBOL }

    fun isSymbol(symbol: String): Boolean = kind == Kind.SYMBOL && text == symbol

    fun isWord(vararg words: String): Boolean = kind == Kind.WORD && text in words
}

/**
 * The tokens of the code of a source file, from the output of the lexer: words, numbers, string literals, and symbols.
 * Comments, whitespace, and line breaks separate tokens and leave no token of their own, so that a rule that matches
 * tokens does not depend on them. [partner] gives the bracket that pairs with a bracket. A template with interpolations
 * is a string token for each literal part, with the tokens of the code of each interpolation between them. The body
 * of a heredoc is a template too, or one string token without substitutions.
 */
class Tokens(
    val file: SourceFile
) {
    private val tokenizer = Tokenizer(file)
    private val list: List<Token> = tokenizer.run()
    private val partners: IntArray = pair(list)
    private val lines: IntArray = IntArray(list.size) { file.lineOf(list[it].start) }

    val size: Int get() = list.size
    val indices: IntRange get() = list.indices

    operator fun get(index: Int): Token = list[index]

    fun getOrNull(index: Int): Token? = list.getOrNull(index)

    /** The index of the bracket that pairs with the bracket at [index], or -1. */
    fun partner(index: Int): Int = partners.getOrElse(index) { -1 }

    /** The line of the token at [index], counted from 1. */
    fun line(index: Int): Int = lines[index]

    /** The string literals of the tokens, each a string token or a template with its interpolations. */
    val literals: Literals = Literals(this, tokenizer.templates())

    internal val innermost: IntArray by lazy { innermost(list, partners) }

    fun isSymbol(
        index: Int,
        symbol: String
    ): Boolean = getOrNull(index)?.isSymbol(symbol) == true

    fun isWord(
        index: Int,
        vararg words: String
    ): Boolean = getOrNull(index)?.isWord(*words) == true

    /** The index of the first token that starts at or after [offset]. */
    fun indexAt(offset: Int): Int {
        var low = 0
        var high = list.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (list[middle].start < offset) low = middle + 1 else high = middle
        }
        return low
    }

    /** The tokens of [range] as one text, with single spaces between the tokens and string literals in quotes. */
    fun render(range: IntRange): String =
        range.joinToString(" ") { index ->
            val token = list[index]
            if (token.kind == Token.Kind.STRING) "\"${token.text}\"" else token.text
        }

    /**
     * The arguments between the parenthesis at [open] and its partner, as index ranges, split at the commas outside
     * nested brackets. Empty arguments, such as after a trailing comma, are left out.
     */
    fun arguments(open: Int): List<IntRange> {
        val close = partner(open)
        if (close < 0) return emptyList()
        val parts = mutableListOf<IntRange>()
        var start = open + 1
        var index = open + 1
        while (index < close) {
            when {
                list[index].kind == Token.Kind.SYMBOL && list[index].text in OPENING -> {
                    index = partner(index) + 1
                }

                list[index].isSymbol(",") -> {
                    parts += start until index
                    start = ++index
                }

                else -> {
                    index++
                }
            }
            if (index <= 0) break
        }
        parts += start until close
        return parts.filter { !it.isEmpty() }
    }

    private companion object {
        val OPENING = setOf("(", "[", "{")
        val CLOSING = mapOf(")" to "(", "]" to "[", "}" to "{")
        const val BARRIER = -2

        fun innermost(
            list: List<Token>,
            partners: IntArray
        ): IntArray {
            val result = IntArray(list.size + 1) { -1 }
            val open = ArrayDeque<Int>()
            for (index in 0..list.size) {
                result[index] = open.lastOrNull()?.takeIf { it >= 0 } ?: -1
                val token = list.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL } ?: continue
                val partner = partners[index]
                if (token.text in OPENING) {
                    open.addLast(index)
                } else if (token.text in CLOSING && partner < 0) {
                    open.addLast(BARRIER)
                } else if (token.text in CLOSING) {
                    while (open.isNotEmpty() && open.removeLast() != partner) continue
                }
            }
            return result
        }

        fun pair(list: List<Token>): IntArray {
            val partners = IntArray(list.size) { -1 }
            val open = ArrayDeque<Int>()
            list.forEachIndexed { index, token ->
                if (token.kind != Token.Kind.SYMBOL) return@forEachIndexed
                if (token.text in OPENING) open.addLast(index)
                val opening = CLOSING[token.text] ?: return@forEachIndexed
                val match = open.indexOfLast { list[it].text == opening }
                if (match >= 0) {
                    val partner = open[match]
                    while (open.size > match) open.removeLast()
                    partners[partner] = index
                    partners[index] = partner
                }
            }
            return partners
        }
    }
}

private class Tokenizer(
    private val file: SourceFile
) {
    private val code = file.code
    private val strings = file.strings.associateBy { it.start }
    private val parts = file.parts.associateByTo(HashMap()) { it.token.start }
    private val unquoted = file.unquoted.associateByTo(HashMap()) { it.start }
    private val members = LinkedHashMap<Span, MutableList<Int>>()
    private val tokens = mutableListOf<Token>()
    private var pos = 0

    fun run(): List<Token> {
        while (pos < code.length) {
            val c = code[pos]
            val part = parts.remove(pos)
            val bare = unquoted.remove(pos)
            when {
                part != null -> literal(part.token, part.content, part.template)
                bare != null -> literal(bare, bare, null)
                c.isWhitespace() -> pos++
                c in QUOTES && string() -> Unit
                c == '`' -> quotedName()
                c.isLetter() || c == '_' || c == '$' -> add(Token.Kind.WORD, pos + word(pos))
                c.isDigit() -> add(Token.Kind.NUMBER, number())
                else -> add(Token.Kind.SYMBOL, pos + (OPERATORS.firstOrNull { code.startsWith(it, pos) }?.length ?: 1))
            }
        }
        return tokens
    }

    /** The tokens of each template by the index of each of its parts, and the text of the template. */
    fun templates(): Map<Int, Pair<IntRange, Span>> =
        members.entries
            .flatMap { (template, indices) ->
                val range = indices.first()..indices.last()
                indices.map { it to (range to template) }
            }.toMap()

    private fun literal(
        token: Span,
        content: Span,
        template: Span?
    ) {
        if (template != null) members.getOrPut(template) { mutableListOf() } += tokens.size
        tokens += Token(Token.Kind.STRING, token.start, token.end, file.text.substring(content.range))
        pos = token.end
    }

    private fun word(from: Int): Int {
        var end = from
        while (end < code.length && wordChar(code[end])) end++
        return end - from
    }

    private fun wordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

    private fun number(): Int {
        var end = pos
        while (end < code.length && (wordChar(code[end]) || decimalPoint(end))) end++
        return end
    }

    private fun decimalPoint(index: Int): Boolean = code[index] == '.' && code.getOrNull(index + 1)?.isDigit() == true

    private fun quoteAt(index: Int): Boolean = index < code.length && code[index] in QUOTES

    private fun string(): Boolean {
        var quotes = 1
        var span: Span? = null
        while (span == null && quoteAt(pos + quotes - 1)) {
            span = strings[pos + quotes]
            if (span == null) quotes++
        }
        if (span != null) {
            var end = span.end
            while (end < code.length && end - span.end < quotes && code[end] in QUOTES) end++
            tokens += Token(Token.Kind.STRING, pos, end, file.text.substring(span.range))
            pos = end
        }
        return span != null
    }

    private fun quotedName() {
        val close = code.indexOf('`', pos + 1).takeIf { it >= 0 && code.indexOf('\n', pos) !in pos..it }
        if (close == null) {
            add(Token.Kind.SYMBOL, pos + 1)
        } else {
            tokens += Token(Token.Kind.WORD, pos, close + 1, file.text.substring(pos + 1, close))
            pos = close + 1
        }
    }

    private fun add(
        kind: Token.Kind,
        end: Int
    ) {
        tokens += Token(kind, pos, end, code.substring(pos, end))
        pos = end
    }

    private companion object {
        const val QUOTES = "\"'`#/"
        private val OPERATORS =
            listOf(
                "===",
                "!==",
                "...",
                "?.",
                "?:",
                "::",
                "->",
                "=>",
                "==",
                "!=",
                "<=",
                ">=",
                "&&",
                "||",
                "!!",
                "+=",
                "-=",
                "*=",
                "/=",
                ":=",
                "<-",
                "..",
                "++",
                "--"
            )
    }
}
