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
    private val comments = mutableListOf<Span>()
    private val strings = mutableListOf<Span>()
    var pos = 0

    private fun blank(range: IntRange) {
        for (i in range) if (out[i] != '\n') out[i] = ' '
    }

    fun string(
        start: Int,
        end: Int,
        literal: Boolean = true
    ) {
        if (literal) strings += Span(start, end)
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
    fun previousCode(): Char? {
        var i = pos - 1
        while (i >= 0 && out[i].isWhitespace()) i--
        return if (i >= 0) out[i] else null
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

    fun quoted(form: StringForm) {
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
        while (pos < text.length) {
            val form = syntax.strings.firstOrNull { text.startsWith(it.open, pos) }
            val block = syntax.blockComment
            when {
                block != null && text.startsWith(block.first, pos) -> blockComment(block)
                syntax.lineComments.any { text.startsWith(it, pos) } -> lineComment()
                syntax.regexLiterals && text[pos] == '/' && regexStarts() -> regexLiteral()
                form != null -> quoted(form)
                else -> pos++
            }
        }
        return result()
    }

    /** Whether a `/` at [pos] opens a regular expression: after an operator, a bracket, or a keyword. */
    private fun regexStarts(): Boolean {
        val previous = previousCode()
        return previous == null || previous in REGEX_AFTER || previousWord() in REGEX_KEYWORDS
    }

    private fun regexLiteral() {
        val start = pos + 1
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
        string(start, minOf(i, text.length))
        pos = minOf(i + 1, text.length)
    }

    private fun closesRegex(
        c: Char,
        inClass: Boolean
    ): Boolean = c == '\n' || (c == '/' && !inClass)

    private fun lineComment() {
        val end = lineEnd(pos)
        comment(pos, end)
        pos = end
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
}

private const val REGEX_AFTER = "(,=:[!&|?{};+-*%<>~^"
private val REGEX_KEYWORDS =
    setOf("return", "typeof", "case", "do", "else", "in", "of", "new", "delete", "void", "throw", "yield", "await")

private class ShellLexer(
    text: String
) : BaseLexer(text) {
    private val heredoc = Regex("""<<-?\s*(['"]?)([A-Za-z_][A-Za-z0-9_]*)\1""")
    private val single = StringForm("'", escapes = false, multiLine = true)
    private val double = StringForm("\"", multiLine = true)

    fun run(): Lexer.Result {
        val pending = ArrayDeque<String>()
        while (pos < text.length) {
            val c = text[pos]
            val match = if (c == '<') heredoc.matchAt(text, pos) else null
            when {
                c == '\n' && pending.isNotEmpty() -> {
                    heredocBodies(pending)
                }

                c == '#' && (pos == 0 || text[pos - 1].isWhitespace() || text[pos - 1] == ';') -> {
                    val end = lineEnd(pos)
                    comment(pos, end)
                    pos = end
                }

                c == '\'' -> {
                    quoted(single)
                }

                c == '"' -> {
                    quoted(double)
                }

                c == '\\' -> {
                    pos += 2
                }

                match != null -> {
                    pending.addLast(match.groupValues[2])
                    pos = match.range.last + 1
                }

                else -> {
                    pos++
                }
            }
        }
        return result()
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
}
