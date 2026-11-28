package de.seuhd.codeslop.cli.lang

/**
 * Blanks out the comments and the contents of the string literals of a source file by the [Syntax] of its language.
 * It does not parse anything else, so a rule that needs the structure of the code matches brackets in the result. A
 * `<` and a name where an expression starts open a JSX element in a file whose extension the syntax lists in `jsx`.
 * Its text is blanked, the strings of its attributes are string literals, and its expressions in braces are code. A
 * `<` that opens no valid element, such as the generic `<T,>(x) =>` or text with `>` or `}`, stays a symbol.
 */
object Lexer {
    class Result(
        val code: String,
        val comments: List<Span>,
        val strings: List<Span>
    )

    fun lex(
        text: String,
        syntax: Syntax,
        path: String = ""
    ): Result =
        when (syntax) {
            is Syntax.CLike -> CLexer(text, syntax, path.substringAfterLast('.', "").lowercase() in syntax.jsx).run()
            Syntax.Shell -> ShellLexer(text).run()
        }
}

private abstract class BaseLexer(
    val text: String
) {
    private val out = StringBuilder(text)

    val code: CharSequence get() = out
    private val comments = mutableListOf<Span>()
    private val strings = mutableListOf<Span>()
    var pos = 0

    var nesting = 0

    /** Blanks the text from [start] to [end], such as the text of a JSX element, which is no string literal. */
    fun hide(
        start: Int,
        end: Int
    ) {
        for (i in start until end) if (out[i] != '\n') out[i] = ' '
    }

    /** Runs [read], and when it fails, undoes what it read and goes on after the first character. */
    fun attempt(read: () -> Boolean) {
        val start = pos
        val counts = comments.size to strings.size
        if (!read()) {
            for (i in start until minOf(pos, text.length)) out[i] = text[i]
            while (comments.size > counts.first) comments.removeLast()
            while (strings.size > counts.second) strings.removeLast()
            pos = start + 1
        }
    }

    fun string(
        start: Int,
        end: Int,
        literal: Boolean = true
    ) {
        if (literal && nesting == 0) strings += Span(start, end)
        hide(start, end)
    }

    fun comment(
        start: Int,
        end: Int
    ) {
        comments += Span(start, end)
        hide(start, end)
    }

    fun previousCode(before: Int = pos): Char? = previousOffset(before).let { if (it >= 0) out[it] else null }

    fun previousOffset(before: Int): Int {
        var i = before - 1
        while (i >= 0 && out[i].isWhitespace()) i--
        return i
    }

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
        return minOf(lastOfRun(text, i, form), text.length)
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
    private val syntax: Syntax.CLike,
    jsx: Boolean
) : BaseLexer(text) {
    private val elements = if (jsx) JsxElements(this) else null

    fun run(): Lexer.Result {
        code(null)
        return result()
    }

    fun code(stop: Char?) {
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
        val hashes = if (syntax.rawHashes) rawHashes(text, pos) else null
        when {
            block != null && text.startsWith(block.first, pos) -> blockComment(block)
            syntax.lineComments.any { text.startsWith(it, pos) } -> commentAt()
            expressionLiteral() -> Unit
            level != null -> longString(level)
            hashes != null -> rawString(hashes)
            form != null -> quoted(form)
            else -> pos++
        }
    }

    private fun rawString(hashes: Int) {
        val delimiter = "#".repeat(hashes)
        val quotes = if (text.startsWith("\"\"\"", pos + hashes)) "\"\"\"" else "\""
        val close = quotes + delimiter
        val escape = "\\" + delimiter
        val contentStart = pos + hashes + quotes.length
        val ends = { text.startsWith(close, pos) || (quotes.length == 1 && text[pos] == '\n') }
        pos = contentStart
        while (pos < text.length && !ends()) {
            when {
                text.startsWith("$escape(", pos) -> interpolate("$escape(" to ")")
                text.startsWith(escape, pos) -> pos += escape.length + 1
                else -> pos++
            }
        }
        val end = minOf(pos, text.length)
        string(contentStart, end)
        pos = minOf(end + if (text.startsWith(close, end)) close.length else 0, text.length)
    }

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
        val end = minOf(lastOfRun(text, pos, form), text.length)
        string(contentStart, end, form.literal)
        pos = minOf(end + if (text.startsWith(form.close, end)) form.close.length else 0, text.length)
    }

    private fun interpolate(interpolation: Pair<String, String>) {
        pos += interpolation.first.length
        nesting++
        code(interpolation.second.single())
        nesting--
        pos = minOf(pos + 1, text.length)
    }

    private fun expressionLiteral(): Boolean {
        val element = elements != null && text[pos] == '<'
        val closingTag = elements != null && text.getOrNull(pos - 1) == '<'
        val regex = syntax.regexLiterals && text[pos] == '/' && !closingTag
        val starts = (element || regex) && regexStarts()
        if (starts && element) elements.read()
        if (starts && regex) {
            val start = pos + 1
            val end = regexEnd(text, start)
            string(start, end)
            pos = minOf(end + 1, text.length)
        }
        return starts
    }

    private fun regexStarts(): Boolean {
        val previous = previousCode()
        return when {
            previous == null -> true
            previous in POSTFIX && postfix(code, previousOffset(pos)) -> false
            else -> previous in REGEX_AFTER || previousWord() in REGEX_KEYWORDS
        }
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

private class JsxElements(
    private val lexer: CLexer
) {
    private val text = lexer.text

    /** Reads the element at the position of the lexer, or only its `<` when it is none. */
    fun read() = lexer.attempt(::element)

    private fun element(): Boolean {
        lexer.pos++
        val name = if (at('>')) "" else name()
        var result: Boolean? = if (name == null) false else null
        while (result == null) {
            space()
            result =
                when {
                    lexer.pos >= text.length -> false
                    text.startsWith("/>", lexer.pos) -> true.also { lexer.pos += 2 }
                    at('>') -> children(name.orEmpty())
                    name.isNullOrEmpty() -> false
                    at('{') -> expression().takeIf { !it }
                    else -> attribute().takeIf { !it }
                }
        }
        return result
    }

    private fun attribute(): Boolean {
        val named = name() != null
        space()
        val bare = !at('=')
        if (!bare) lexer.pos++
        space()
        return named && (bare || value())
    }

    private fun value(): Boolean =
        when {
            at('"') || at('\'') -> quoted()
            at('{') -> expression()
            at('<') -> element()
            else -> false
        }

    private fun quoted(): Boolean {
        val close = text.indexOf(text[lexer.pos], lexer.pos + 1)
        if (close >= 0) {
            lexer.string(lexer.pos + 1, close)
            lexer.pos = close + 1
        }
        return close >= 0
    }

    private fun expression(): Boolean {
        lexer.pos++
        lexer.code('}')
        val closed = at('}')
        if (closed) lexer.pos++
        return closed
    }

    private fun children(name: String): Boolean {
        lexer.pos++
        var result: Boolean? = null
        while (result == null) {
            val start = lexer.pos
            while (lexer.pos < text.length && text[lexer.pos] !in BOUNDS) lexer.pos++
            lexer.hide(start, lexer.pos)
            result =
                when {
                    lexer.pos >= text.length || at('>') || at('}') -> false
                    text.startsWith("</", lexer.pos) -> closing(name)
                    at('<') -> element().takeIf { !it }
                    else -> expression().takeIf { !it }
                }
        }
        return result
    }

    private fun closing(name: String): Boolean {
        lexer.pos += 2
        space()
        val closed = name().orEmpty() == name
        space()
        val ends = at('>')
        if (ends) lexer.pos++
        return closed && ends
    }

    private fun name(): String? {
        val start = lexer.pos
        val first = text.getOrNull(start)
        if (first != null && (first.isLetter() || first in "_$")) {
            while (lexer.pos < text.length && (text[lexer.pos].isLetterOrDigit() || text[lexer.pos] in NAME)) {
                lexer.pos++
            }
        }
        return text.substring(start, lexer.pos).ifEmpty { null }
    }

    private fun space() {
        while (lexer.pos < text.length && text[lexer.pos].isWhitespace()) lexer.pos++
    }

    private fun at(c: Char): Boolean = text.getOrNull(lexer.pos) == c

    private companion object {
        const val NAME = "_$-.:"
        const val BOUNDS = "<{>}"
    }
}

private fun rawHashes(
    text: String,
    at: Int
): Int? {
    var i = at
    while (text.getOrNull(i) == '#') i++
    return (i - at).takeIf { it > 0 && text.getOrNull(i) == '"' }
}

private fun lastOfRun(
    text: String,
    close: Int,
    form: StringForm
): Int {
    var i = close
    while (form.lastOfRun && text.startsWith(form.close, i + 1)) i++
    return i
}

private fun longBracket(
    text: String,
    at: Int
): Int? {
    var i = at + 1
    while (text.getOrNull(i) == '=') i++
    return if (text.getOrNull(at) == '[' && text.getOrNull(i) == '[') i - at - 1 else null
}

private fun closeLongBracket(
    text: String,
    from: Int,
    level: Int
): Int = text.indexOf("]" + "=".repeat(level) + "]", from).let { if (it < 0) text.length else it }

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

    private fun commentStarts(): Boolean = pos == 0 || text[pos - 1].isWhitespace() || text[pos - 1] == ';'

    private fun lineComment() {
        val end = lineEnd(pos)
        comment(pos, end)
        pos = end
    }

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
