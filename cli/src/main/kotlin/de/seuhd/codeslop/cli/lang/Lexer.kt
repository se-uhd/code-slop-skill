package de.seuhd.codeslop.cli.lang

/**
 * Blanks out the comments and the contents of the string literals of a source file by the [Syntax] of its language.
 * It does not parse anything else, so a rule that needs the structure of the code matches brackets in the result.
 */
object Lexer {
    class Result(
        val code: String,
        val comments: List<Span>,
        val strings: List<Span>
    )

    fun lex(
        text: String,
        syntax: Syntax
    ): Result =
        when (syntax) {
            is Syntax.CLike -> CLexer(text, syntax).run()
            Syntax.Shell -> ShellLexer(text).run()
        }
}

private abstract class BaseLexer(
    val text: String
) {
    private val out = StringBuilder(text)

    /** The text with the comments and strings blanked so far. */
    val code: CharSequence get() = out
    private val comments = mutableListOf<Span>()
    private val strings = mutableListOf<Span>()
    var pos = 0

    /** The depth of the interpolations around [pos], in which a string is part of the literal around it. */
    var nesting = 0

    private fun blank(range: IntRange) {
        for (i in range) if (out[i] != '\n') out[i] = ' '
    }

    fun string(
        start: Int,
        end: Int,
        literal: Boolean = true
    ) {
        if (literal && nesting == 0) strings += Span(start, end)
        blank(start until end)
    }

    fun comment(
        start: Int,
        end: Int
    ) {
        comments += Span(start, end)
        blank(start until end)
    }

    /** The last character before [pos] that is neither blank nor in a comment, or null at the start. */
    fun previousCode(before: Int = pos): Char? = previousOffset(before).let { if (it >= 0) out[it] else null }

    /** The offset of the last character before [before] that is not blank, or -1. */
    fun previousOffset(before: Int): Int {
        var i = before - 1
        while (i >= 0 && out[i].isWhitespace()) i--
        return i
    }

    /** The word that ends right before [pos], ignoring blanks, such as `return`. */
    fun previousWord(): String {
        var end = pos
        while (end > 0 && out[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0 && out[start - 1].isLetter()) start--
        return out.substring(start, end)
    }

    fun lineEnd(from: Int): Int = text.indexOf('\n', from).let { if (it < 0) text.length else it }

    fun closingQuote(
        from: Int,
        form: StringForm
    ): Int {
        var i = from
        while (i < text.length && !text.startsWith(form.close, i)) {
            if (!form.multiLine && text[i] == '\n') return i
            i += if (form.escapes && text[i] == '\\') 2 else 1
        }
        return minOf(i, text.length)
    }

    open fun quoted(form: StringForm) {
        val contentStart = pos + form.open.length
        val end = closingQuote(contentStart, form)
        string(contentStart, end, form.literal)
        pos = minOf(end + form.close.length, text.length)
    }

    fun result(): Lexer.Result = Lexer.Result(out.toString(), comments, strings)
}

private class CLexer(
    text: String,
    private val syntax: Syntax.CLike
) : BaseLexer(text) {
    fun run(): Lexer.Result {
        code(null)
        return result()
    }

    /**
     * Lexes code from [pos] up to the bracket [stop] that closes an interpolation, or to the end of the text without
     * one. [pos] then stands on [stop].
     */
    private fun code(stop: Char?) {
        val open = OPENING[stop]
        var depth = 0
        while (pos < text.length) {
            val c = text[pos]
            if (c == stop && depth == 0) return
            if (c == open) depth++
            if (c == stop) depth--
            token()
        }
    }

    private fun token() {
        val form = syntax.strings.firstOrNull { text.startsWith(it.open, pos) }
        val block = syntax.blockComment
        val level = if (syntax.longBrackets) longBracket(text, pos) else null
        when {
            block != null && text.startsWith(block.first, pos) -> blockComment(block)
            syntax.lineComments.any { text.startsWith(it, pos) } -> commentAt()
            syntax.regexLiterals && text[pos] == '/' && regexStarts() -> regexLiteral()
            level != null -> longString(level)
            form != null -> quoted(form)
            else -> pos++
        }
    }

    /** A line comment, or with long brackets a block comment such as `--[==[ ]==]`. */
    private fun commentAt() {
        val marker = syntax.lineComments.first { text.startsWith(it, pos) }
        val level = if (syntax.longBrackets) longBracket(text, pos + marker.length) else null
        val start = pos
        val end =
            if (level == null) {
                lineEnd(pos)
            } else {
                minOf(closeLongBracket(text, pos + marker.length + level + 2, level) + level + 2, text.length)
            }
        comment(start, end)
        pos = end
    }

    private fun longString(level: Int) {
        val start = pos + level + 2
        val close = closeLongBracket(text, start, level)
        string(start, close)
        pos = minOf(close + level + 2, text.length)
    }

    override fun quoted(form: StringForm) {
        val interpolation = form.interpolation ?: return super.quoted(form)
        val contentStart = pos + form.open.length
        pos = contentStart
        while (pos < text.length && !text.startsWith(form.close, pos)) {
            when {
                text.startsWith(interpolation.first, pos) -> interpolate(interpolation)
                !form.multiLine && text[pos] == '\n' -> break
                form.escapes && text[pos] == '\\' -> pos += 2
                else -> pos++
            }
        }
        val end = minOf(pos, text.length)
        string(contentStart, end, form.literal)
        pos = minOf(end + if (text.startsWith(form.close, end)) form.close.length else 0, text.length)
    }

    /** Lexes the code of an interpolation such as `${ }`, with its strings and comments, up to its closing bracket. */
    private fun interpolate(interpolation: Pair<String, String>) {
        pos += interpolation.first.length
        nesting++
        code(interpolation.second.single())
        nesting--
        pos = minOf(pos + 1, text.length)
    }

    /** Whether a `/` at [pos] opens a regular expression: after an operator, a bracket, or a keyword. */
    private fun regexStarts(): Boolean {
        val previous = previousCode()
        return when {
            previous == null -> true
            previous in POSTFIX && postfix(code, previousOffset(pos)) -> false
            else -> previous in REGEX_AFTER || previousWord() in REGEX_KEYWORDS
        }
    }

    private fun regexLiteral() {
        val start = pos + 1
        val end = regexEnd(text, start)
        string(start, end)
        pos = minOf(end + 1, text.length)
    }

    private fun blockComment(delimiters: Pair<String, String>) {
        val (open, close) = delimiters
        val start = pos
        var depth = 0
        while (pos < text.length) {
            if (text.startsWith(open, pos)) {
                depth = if (syntax.nestedBlockComments) depth + 1 else 1
                pos += open.length
            } else if (text.startsWith(close, pos)) {
                depth--
                pos += close.length
                if (depth == 0) break
            } else {
                pos++
            }
        }
        comment(start, pos)
    }

    private companion object {
        private val OPENING = mapOf('}' to '{', ')' to '(', ']' to '[')
        const val POSTFIX = "!+-"
    }
}

/** The level of the long bracket `[`, `=` repeated level times, `[` that opens at [at] in [text], or null. */
private fun longBracket(
    text: String,
    at: Int
): Int? {
    var i = at + 1
    while (text.getOrNull(i) == '=') i++
    return if (text.getOrNull(at) == '[' && text.getOrNull(i) == '[') i - at - 1 else null
}

/** The offset of the long bracket of [level] that closes from [from] on in [text], or the end of the text. */
private fun closeLongBracket(
    text: String,
    from: Int,
    level: Int
): Int = text.indexOf("]" + "=".repeat(level) + "]", from).let { if (it < 0) text.length else it }

/** The offset of the `/` that ends the regular expression whose body starts at [start], or of the line end. */
private fun regexEnd(
    text: String,
    start: Int
): Int {
    var i = start
    var inClass = false
    while (i < text.length && !closesRegex(text[i], inClass)) {
        when (text[i]) {
            '\\' -> i++
            '[' -> inClass = true
            ']' -> inClass = false
        }
        i++
    }
    return minOf(i, text.length)
}

private fun closesRegex(
    c: Char,
    inClass: Boolean
): Boolean = c == '\n' || (c == '/' && !inClass)

/**
 * Whether the operator that ends at [last] in [code] is the postfix `!` of a non-null assertion or a postfix `++` or
 * `--`, after which a `/` divides.
 */
private fun postfix(
    code: CharSequence,
    last: Int
): Boolean {
    val operator = code[last]
    val first = if (operator == '!') last else last - 1
    var before = first - 1
    while (before >= 0 && code[before].isWhitespace()) before--
    val operand = before >= 0 && (code[before].isLetterOrDigit() || code[before] in "_$)]")
    return (operator == '!' || code.getOrNull(first) == operator) && operand
}

private const val REGEX_AFTER = "(,=:[!&|?{};+-*%<>~^"
private val REGEX_KEYWORDS =
    setOf("return", "typeof", "case", "do", "else", "in", "of", "new", "delete", "void", "throw", "yield", "await")

private class ShellLexer(
    text: String
) : BaseLexer(text) {
    private val heredoc = Regex("""<<-?\s*\\?(['"]?)([A-Za-z_][A-Za-z0-9_]*)\1""")
    private val single = StringForm("'", escapes = false, multiLine = true)
    private val double = StringForm("\"", multiLine = true)
    private val ansiC = StringForm("'", multiLine = true)

    fun run(): Lexer.Result {
        val pending = ArrayDeque<String>()
        while (pos < text.length) {
            val c = text[pos]
            when {
                c == '\n' && pending.isNotEmpty() -> heredocBodies(pending)
                c == '#' && commentStarts() -> lineComment()
                c == '$' || c == '\'' || c == '"' -> quote(c)
                c == '\\' -> pos += 2
                text.startsWith("((", pos) -> arithmetic()
                c == '<' -> redirection(pending)
                else -> pos++
            }
        }
        return result()
    }

    /** Whether a `#` at [pos] starts a word, and with it a comment. */
    private fun commentStarts(): Boolean = pos == 0 || text[pos - 1].isWhitespace() || text[pos - 1] == ';'

    private fun lineComment() {
        val end = lineEnd(pos)
        comment(pos, end)
        pos = end
    }

    /** A quoted string, or `$'...'`, which knows backslash escapes such as `\'`. */
    private fun quote(c: Char) {
        when {
            c == '"' -> {
                quoted(double)
            }

            c == '\'' -> {
                quoted(single)
            }

            text.startsWith("'", pos + 1) -> {
                pos++
                quoted(ansiC)
            }

            else -> {
                pos++
            }
        }
    }

    /** `((...))` and `$((...))`, in which `<<` shifts and `#` is no comment, up to the matching brackets. */
    private fun arithmetic() {
        var depth = 0
        while (pos < text.length) {
            when (text[pos]) {
                '(' -> depth++
                ')' -> depth--
            }
            pos++
            if (depth == 0) return
        }
    }

    /** A here-string `<<<`, which has no body, or a heredoc `<<WORD`, whose body follows the line. */
    private fun redirection(pending: ArrayDeque<String>) {
        val match = heredoc.matchAt(text, pos)
        when {
            text.startsWith("<<<", pos) -> pos += HERE_STRING.length
            match != null -> pending.addLast(match.groupValues[2]).also { pos = match.range.last + 1 }
            else -> pos++
        }
    }

    private fun heredocBodies(pending: ArrayDeque<String>) {
        pos++
        while (pending.isNotEmpty()) {
            val delimiter = pending.removeFirst()
            val start = pos
            while (pos < text.length && text.substring(pos, lineEnd(pos)).trim() != delimiter) pos = lineEnd(pos) + 1
            string(start, minOf(pos, text.length))
            pos = minOf(lineEnd(pos), text.length)
        }
    }

    private companion object {
        const val HERE_STRING = "<<<"
    }
}
