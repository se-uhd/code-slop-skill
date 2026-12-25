package de.seuhd.codeslop.cli.lang

/**
 * Blanks the comments and the contents of string literals in a source file, following the [Syntax] of its language. It
 * parses nothing else, so a rule that needs the structure of the code matches brackets in the result. An interpolation
 * in a template stays code, and each literal part of the template is a string literal. In a file with an extension in
 * `jsx`, a `<` and a name where an expression starts open a JSX element. Its text is blanked, its attribute strings are
 * string literals, and its expressions in braces are code. A `<` that does not open a valid element, such as the
 * generic `<T,>(x) =>` or text with `>` or `}`, stays a symbol.
 */
object Lexer {
    /**
     * The output of the lexer. [unquoted] holds the string literals without an opening quote, such as the heredoc
     * bodies in a shell script, each a string token of its whole text.
     */
    class Result(
        val code: String,
        val comments: List<Span>,
        val strings: List<Span>,
        val parts: List<TemplatePart> = emptyList(),
        val unquoted: List<Span> = emptyList()
    )

    fun lex(
        text: String,
        syntax: Syntax,
        path: String = ""
    ): Result =
        when (syntax) {
            is Syntax.CLike -> CLexer(text, syntax, path.substringAfterLast('.', "").lowercase() in syntax.jsx).run()
            Syntax.Yaml -> YamlLexer(text).run()
        }
}

/**
 * A literal part of a string template with interpolations, such as `"a ${` and `} b"` in `"a ${x} b"`. [token] spans
 * the part with the delimiters in its string token, and [content] spans its text. The parts of one template share
 * [template], the template text between its quotes.
 */
data class TemplatePart(
    val token: Span,
    val content: Span,
    val template: Span
)

private class Interpolation(
    val start: Int,
    val codeStart: Int,
    val codeEnd: Int,
    val end: Int
)

private abstract class BaseLexer(
    val text: String
) {
    val code: CharSequence
        field = StringBuilder(text)

    private val comments = mutableListOf<Span>()
    private val strings = mutableListOf<Span>()
    private val parts = mutableListOf<TemplatePart>()
    var pos = 0

    /** Blanks the text from [start] to [end], such as the text of a JSX element, which is not a string literal. */
    fun hide(
        start: Int,
        end: Int
    ) {
        for (i in start until end) if (code[i] != '\n') code[i] = ' '
    }

    /** Runs [read]. When it fails, undoes what it read and continues after the first character. */
    fun attempt(read: () -> Boolean) {
        val start = pos
        val counts = Triple(comments.size, strings.size, parts.size)
        if (!read()) {
            for (i in start until minOf(pos, text.length)) code[i] = text[i]
            while (comments.size > counts.first) comments.removeLast()
            while (strings.size > counts.second) strings.removeLast()
            while (parts.size > counts.third) parts.removeLast()
            pos = start + 1
        }
    }

    fun string(
        start: Int,
        end: Int,
        literal: Boolean = true
    ) {
        if (literal) strings += Span(start, end)
        hide(start, end)
    }

    /**
     * Records the literal that opens at [open], with its text from [contentStart] to [contentEnd] and its closing
     * delimiter up to [tokenEnd]. Between its [interpolations], each literal part is a string of its own, and the code
     * of an interpolation stays code. The delimiters of an interpolation are blanked with the string.
     */
    fun literal(
        open: Int,
        contentStart: Int,
        contentEnd: Int,
        tokenEnd: Int,
        interpolations: List<Interpolation> = emptyList(),
        literal: Boolean = true
    ) {
        if (interpolations.isEmpty()) return string(contentStart, contentEnd, literal)
        val template = Span(contentStart, contentEnd)
        val opens = listOf(open to contentStart) + interpolations.map { it.codeEnd to it.end }
        val closes = interpolations.map { it.codeStart to it.start } + (tokenEnd to contentEnd)
        for ([index, opening] in opens.withIndex()) {
            val [tokenStart, start] = opening
            val [end, content] = closes[index]
            string(start, content, literal)
            parts += TemplatePart(Span(tokenStart, end), Span(start, content), template)
        }
        for (interpolation in interpolations) {
            hide(interpolation.start, interpolation.codeStart)
            hide(interpolation.codeEnd, interpolation.end)
        }
    }

    fun comment(
        start: Int,
        end: Int
    ) {
        comments += Span(start, end)
        hide(start, end)
    }

    fun previousCode(before: Int = pos): Char? = previousOffset(before).let { if (it >= 0) code[it] else null }

    fun previousOffset(before: Int): Int {
        var i = before - 1
        while (i >= 0 && code[i].isWhitespace()) i--
        return i
    }

    fun previousWord(): String {
        var end = pos
        while (end > 0 && code[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0 && code[start - 1].isLetter()) start--
        return code.substring(start, end)
    }

    fun lineEnd(from: Int): Int = text.indexOf('\n', from).let { if (it < 0) text.length else it }

    /** Reads the literal of [form] whose opening, with its prefix, is [opening] characters long. */
    open fun quoted(
        form: StringForm,
        opening: Int = form.open.length
    ) {
        val contentStart = pos + opening
        val end = closingQuote(text, contentStart, form)
        string(contentStart, end, form.literal)
        pos = minOf(end + form.close.length, text.length)
    }

    fun result(unquoted: List<Span> = emptyList()): Lexer.Result =
        Lexer.Result(code.toString(), comments, strings.sortedBy { it.start }, parts, unquoted)
}

private class CLexer(
    text: String,
    private val syntax: Syntax.CLike,
    jsx: Boolean
) : BaseLexer(text) {
    private val elements = if (jsx) JsxElements(this) else null
    private val templates = Templates(this)
    private val heredocs = Heredocs(this).takeIf { syntax.heredocs }

    fun run(): Lexer.Result {
        code(null)
        return result(heredocs?.bodies.orEmpty())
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

    fun token() {
        val form = syntax.strings.firstNotNullOfOrNull { form -> opening(text, pos, form)?.let { form to it } }
        val block = syntax.blockComment
        val level = if (syntax.longBrackets) longBracket(text, pos) else null
        val hashes = if (syntax.rawHashes) rawHashes(text, pos) else null
        when {
            skipped() -> Unit
            block != null && text.startsWith(block.first, pos) -> blockComment(block)
            lineComment() -> commentAt()
            expressionLiteral() -> Unit
            level != null -> longString(level)
            hashes != null -> rawString(hashes)
            form != null -> quoted(form.first, form.second)
            else -> pos++
        }
    }

    private fun rawString(hashes: Int) {
        val open = pos
        val delimiter = "#".repeat(hashes)
        val quotes = if (text.startsWith("\"\"\"", pos + hashes)) "\"\"\"" else "\""
        val close = quotes + delimiter
        val escape = "\\" + delimiter
        val contentStart = pos + hashes + quotes.length
        val ends = { text.startsWith(close, pos) || (quotes.length == 1 && text[pos] == '\n') }
        val interpolations = mutableListOf<Interpolation>()
        pos = contentStart
        while (pos < text.length && !ends()) {
            when {
                text.startsWith("$escape(", pos) -> interpolations += templates.interpolate("$escape(" to ")")
                text.startsWith(escape, pos) -> pos += escape.length + 1
                else -> pos++
            }
        }
        val end = minOf(pos, text.length)
        val tokenEnd = minOf(end + if (text.startsWith(close, end)) close.length else 0, text.length)
        literal(open, contentStart, end, tokenEnd, interpolations)
        pos = tokenEnd
    }

    private fun commentAt() {
        val marker = syntax.lineComments.first { text.startsWith(it, pos) }
        val level = if (syntax.longBrackets) longBracket(text, pos + marker.length) else null
        val start = pos
        var end =
            if (level == null) {
                lineEnd(pos)
            } else {
                minOf(closeLongBracket(text, pos + marker.length + level + 2, level) + level + 2, text.length)
            }
        val continued = {
            syntax.continuedComments &&
                text.substring(start, end).takeLastWhile { it == '\\' }.length % 2 == 1
        }
        while (end < text.length && continued()) end = lineEnd(end + 1)
        comment(start, end)
        pos = end
    }

    private fun lineComment(): Boolean {
        val before = text.getOrNull(pos - 1)
        val word = before == null || before.isWhitespace() || before in WORD_ENDS
        return syntax.lineComments.any { text.startsWith(it, pos) } &&
            (!syntax.lineStartComments || text.substring(text.lastIndexOf('\n', pos - 1) + 1, pos).isBlank()) &&
            (!syntax.wordComments || word) &&
            !(syntax.escapedComments && before == '\\')
    }

    private fun skipped(): Boolean {
        val escaped = syntax.escapes && text[pos] == '\\'
        if (escaped) pos += 2
        return escaped || heredocs?.token() == true
    }

    private fun longString(level: Int) {
        val start = pos + level + 2
        val close = closeLongBracket(text, start, level)
        string(start, close)
        pos = minOf(close + level + 2, text.length)
    }

    override fun quoted(
        form: StringForm,
        opening: Int
    ) {
        val interpolation = form.interpolation ?: return super.quoted(form, opening)
        val contentStart = pos + opening
        val open = contentStart - form.open.length
        val prefix = form.interpolationPrefix
        val extra = prefix?.toString()?.repeat(maxOf(open - pos - 1, 0)).orEmpty()
        val prefixed = form.copy(names = form.names?.let { extra + it })
        pos = contentStart
        val interpolations = templates.read(prefixed, extra + interpolation.first to interpolation.second)
        val end = minOf(lastOfRun(text, pos, form), text.length)
        val tokenEnd = minOf(end + if (text.startsWith(form.close, end)) form.close.length else 0, text.length)
        literal(open, contentStart, end, tokenEnd, interpolations, form.literal)
        pos = tokenEnd
    }

    private fun expressionLiteral(): Boolean {
        val element = elements != null && text[pos] == '<'
        val closingTag = elements != null && text.getOrNull(pos - 1) == '<'
        val regex = syntax.regexLiterals && text[pos] == '/' && !closingTag
        val starts = (element || regex) && regexStarts(this)
        if (starts && element) elements.read()
        if (starts && regex) {
            val start = pos + 1
            val end = regexEnd(text, start)
            string(start, end)
            pos = minOf(end + 1, text.length)
        }
        return starts
    }

    private fun blockComment(delimiters: Pair<String, String>) {
        val [open, close] = delimiters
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
    }
}

private class Templates(
    private val lexer: CLexer
) {
    private val text = lexer.text
    private val fields = FormatFields(lexer)

    fun read(
        form: StringForm,
        interpolation: Pair<String, String>
    ): List<Interpolation> {
        val interpolations = mutableListOf<Interpolation>()
        while (lexer.pos < text.length && !text.startsWith(form.close, lexer.pos)) {
            val name = name(text, lexer.pos, form.names)
            when {
                form.fields && fields.read(form, interpolation, interpolations) -> Unit
                text.startsWith(interpolation.first, lexer.pos) -> interpolations += interpolate(interpolation)
                name != null -> interpolations += name.also { lexer.pos = it.end }
                !form.multiLine && text[lexer.pos] == '\n' -> break
                form.escapes && text[lexer.pos] == '\\' -> lexer.pos += 2
                else -> lexer.pos++
            }
        }
        return interpolations
    }

    fun interpolate(interpolation: Pair<String, String>): Interpolation {
        val start = lexer.pos
        lexer.pos += interpolation.first.length
        val codeStart = lexer.pos
        lexer.code(interpolation.second.single())
        val codeEnd = minOf(lexer.pos, text.length)
        lexer.pos = minOf(lexer.pos + 1, text.length)
        return Interpolation(start, codeStart, codeEnd, lexer.pos)
    }
}

private class FormatFields(
    private val lexer: CLexer
) {
    private val text = lexer.text

    /** Reads a doubled bracket, a field, or an escape at the position, as a format string does, or returns false. */
    fun read(
        form: StringForm,
        interpolation: Pair<String, String>,
        interpolations: MutableList<Interpolation>
    ): Boolean {
        val escape = form.escapes && text[lexer.pos] == '\\'
        when {
            doubled(interpolation) -> lexer.pos += 2
            text.startsWith(interpolation.first, lexer.pos) -> interpolations += field(form, interpolation)
            escape -> lexer.pos += escape(form, interpolation)
            else -> return false
        }
        return true
    }

    private fun ends(
        form: StringForm,
        close: String
    ): Boolean {
        val pos = lexer.pos
        val line = !form.multiLine && text.getOrNull(pos) == '\n'
        return pos >= text.length || line || text.startsWith(close, pos) || text.startsWith(form.close, pos)
    }

    private fun doubled(interpolation: Pair<String, String>): Boolean =
        text.startsWith(interpolation.first.repeat(2), lexer.pos) ||
            text.startsWith(interpolation.second.repeat(2), lexer.pos)

    private fun escape(
        form: StringForm,
        interpolation: Pair<String, String>
    ): Int {
        val named = if (form.namedEscapes) NAMED_ESCAPE.matchAt(text, lexer.pos) else null
        val next = lexer.pos + 1
        val bracket = text.startsWith(interpolation.first, next) || text.startsWith(interpolation.second, next)
        return when {
            named != null -> named.value.length
            bracket -> 1
            else -> 2
        }
    }

    private fun field(
        form: StringForm,
        interpolation: Pair<String, String>
    ): List<Interpolation> {
        val start = lexer.pos
        val codes = mutableListOf<Span>()
        replacement(form, interpolation, codes)
        return codes.mapIndexed { index, code ->
            val open = if (index == 0) start else code.start
            Interpolation(open, code.start, code.end, codes.getOrNull(index + 1)?.start ?: lexer.pos)
        }
    }

    private fun replacement(
        form: StringForm,
        interpolation: Pair<String, String>,
        codes: MutableList<Span>
    ) {
        val [open, close] = interpolation
        lexer.pos += open.length
        val codeStart = lexer.pos
        code(close)
        codes += Span(codeStart, lexer.pos)
        while (!ends(form, close)) {
            if (text.startsWith(open, lexer.pos)) replacement(form, interpolation, codes) else lexer.pos++
        }
        if (text.startsWith(close, lexer.pos)) lexer.pos += close.length
    }

    private fun code(close: String) {
        var depth = 0
        while (lexer.pos < text.length && !(depth == 0 && codeEnds(close))) {
            when (text[lexer.pos]) {
                in OPENING -> depth++
                in CLOSING -> depth = maxOf(depth - 1, 0)
            }
            lexer.token()
        }
    }

    private fun codeEnds(close: String): Boolean =
        when (text[lexer.pos]) {
            ':' -> true
            '!' -> text.getOrNull(lexer.pos + 1) != '='
            '=' -> debug(close)
            else -> text.startsWith(close, lexer.pos)
        }

    private fun debug(close: String): Boolean {
        var next = lexer.pos + 1
        while (next < text.length && text[next].isWhitespace()) next++
        return text.startsWith(close, next) || text.getOrNull(next) in FIELD_PARTS
    }

    private companion object {
        const val OPENING = "([{"
        const val CLOSING = ")]}"
        private val FIELD_PARTS = setOf('!', ':')
        private val NAMED_ESCAPE = Regex("""\\N\{[\w -]+}""")
    }
}

private class JsxElements(
    private val lexer: CLexer
) {
    private val text = lexer.text

    /** Reads the JSX element at the lexer position, or only the `<` when no element starts there. */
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

private fun closingQuote(
    text: String,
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

private fun opening(
    text: String,
    at: Int,
    form: StringForm
): Int? {
    var run = 0
    while (form.interpolationPrefix != null && text.getOrNull(at + run) == form.interpolationPrefix) run++
    if (form.prefixes.isEmpty()) return (run + form.open.length).takeIf { text.startsWith(form.open, at + run) }
    val prefix =
        form.prefixes.firstOrNull {
            text.regionMatches(at, it, 0, it.length, ignoreCase = true) && text.startsWith(form.open, at + it.length)
        }
    val word = text.getOrNull(at - 1)?.let { it.isLetterOrDigit() || it == '_' } == true
    return prefix?.takeIf { !word }?.let { it.length + form.open.length }
}

private fun name(
    text: String,
    at: Int,
    marker: String?
): Interpolation? {
    val start =
        marker
            ?.takeIf { text.startsWith(it, at) }
            ?.let { at + it.length }
            ?.takeIf { index -> text.getOrNull(index).let { it != null && (it.isLetter() || it == '_') } }
            ?: return null
    var end = start
    while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
    return Interpolation(at, start, end, end)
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

private fun regexStarts(lexer: BaseLexer): Boolean =
    when (val previous = lexer.previousCode()) {
        null -> true
        in POSTFIX if postfix(lexer.code, lexer.previousOffset(lexer.pos)) -> false
        else -> previous in REGEX_AFTER || lexer.previousWord() in REGEX_KEYWORDS
    }

// External: https://www.gnu.org/software/bash/manual/html_node/Definitions.html the metacharacters, which end a
// word, so that a # after one of them, after a blank, or at the start of the text starts a word and a comment
private const val WORD_ENDS = "|&;()<>"
private const val POSTFIX = "!+-"
private const val REGEX_AFTER = "(,=:[!&|?{};+-*%<>~^"
private val REGEX_KEYWORDS =
    setOf("return", "typeof", "case", "do", "else", "in", "of", "new", "delete", "void", "throw", "yield", "await")

private class Heredoc(
    private val delimiter: String,
    private val tabs: Boolean
) {
    fun closes(line: String): Boolean = (if (tabs) line.trimStart('\t') else line) == delimiter
}

private class Heredocs(
    private val lexer: BaseLexer
) {
    private val text = lexer.text
    private val pending = ArrayDeque<Heredoc>()
    val bodies = mutableListOf<Span>()

    /**
     * Reads, at the position of the lexer, a heredoc operator, a here-string `<<<`, or, at a line break, the bodies of
     * the heredocs that the line opened. Returns whether it read one.
     */
    fun token(): Boolean {
        val at = lexer.pos
        val match = HEREDOC.matchAt(text, at)
        when {
            text.startsWith(HERE_STRING, at) -> {
                lexer.pos = at + HERE_STRING.length
            }

            match != null -> {
                val delimiter = match.groups["delimiter"]?.value.orEmpty()
                pending.addLast(Heredoc(delimiter, match.groups["tabs"]?.value == "-"))
                lexer.pos = match.range.last + 1
            }

            text.startsWith("<<", at) -> {
                lexer.pos = at + 1
            }

            text[at] == '\n' -> {
                read()
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun read() {
        lexer.pos++
        while (pending.isNotEmpty()) {
            val heredoc = pending.removeFirst()
            val start = lexer.pos
            var stop = text.length
            while (lexer.pos < text.length) {
                val end = lexer.lineEnd(lexer.pos)
                if (heredoc.closes(text.substring(lexer.pos, end))) {
                    stop = end
                    break
                }
                lexer.pos = end + 1
            }
            val end = minOf(lexer.pos, text.length)
            lexer.string(start, end)
            bodies += Span(start, end)
            lexer.pos = minOf(stop + 1, text.length)
        }
    }

    private companion object {
        const val HERE_STRING = "<<<"
        private val HEREDOC =
            Regex("""<<(?<tabs>-?)[ \t]*\\?(?<quote>['"]?)(?<delimiter>[A-Za-z_]\w*)\k<quote>""")
    }
}

private class YamlLexer(
    text: String
) : BaseLexer(text) {
    fun run(): Lexer.Result {
        while (pos < text.length) token()
        return result()
    }

    private fun token() {
        val c = text[pos]
        when {
            c == '#' && (pos == 0 || text[pos - 1].isWhitespace()) -> {
                comment(pos, lineEnd(pos))
                pos = lineEnd(pos)
            }

            c == '"' && valueStarts(pos) -> {
                quoted(DOUBLE)
            }

            c == '\'' && valueStarts(pos) -> {
                single()
            }

            (c == '|' || c == '>') && valueStarts(pos) && BLOCK.matchAt(text, pos)?.range?.last == lineEnd(pos) - 1 -> {
                block()
            }

            else -> {
                pos++
            }
        }
    }

    private fun valueStarts(at: Int): Boolean {
        var i = at - 1
        while (i >= 0 && text[i] in BLANKS) i--
        return when {
            i < 0 || text[i] == '\n' || text[i] in FLOW -> true
            i == at - 1 -> false
            else -> afterIndicator(i)
        }
    }

    private fun afterIndicator(i: Int): Boolean {
        var word = i
        while (word > 0 && !text[word - 1].isWhitespace()) word--
        return when {
            text[word] in PROPERTIES -> valueStarts(word)
            text[i] == ':' -> true
            else -> text[i] in INDICATORS && (i == 0 || text[i - 1].isWhitespace())
        }
    }

    private fun single() {
        val start = pos + 1
        var i = start
        while (i < text.length && !(text[i] == '\'' && text.getOrNull(i + 1) != '\'')) {
            i += if (text[i] == '\'') 2 else 1
        }
        string(start, i)
        pos = minOf(i + 1, text.length)
    }

    private fun block() {
        val header = lineEnd(pos)
        val hash = text.indexOf('#', pos)
        if (hash in pos until header) comment(hash, header)
        val parent = parentIndent(pos)
        val start = minOf(header + 1, text.length)
        var end = start
        var line = start
        while (line < text.length) {
            val next = lineEnd(line)
            val content = text.substring(line, next)
            if (content.isNotBlank() && content.takeWhile { it == ' ' }.length <= parent) break
            if (content.isNotBlank()) end = next
            line = next + 1
        }
        string(start, end)
        pos = maxOf(end, header)
    }

    private fun parentIndent(at: Int): Int {
        val lineStart = text.lastIndexOf('\n', at - 1) + 1
        var i = lineStart
        while (text[i] == ' ') i++
        var node = i - lineStart
        while (text[i] == '-' && text[i + 1].let { it == ' ' || it == '\t' }) {
            node = i - lineStart
            i++
            while (text[i] == ' ' || text[i] == '\t') i++
        }
        return if (i == at) node else i - lineStart
    }

    private companion object {
        const val BLANKS = " \t"
        const val FLOW = "[{,"
        const val PROPERTIES = "!&"
        const val INDICATORS = "-?"
        private val DOUBLE = StringForm("\"", multiLine = true)
        private val BLOCK = Regex("""[|>](?:[1-9][-+]?|[-+][1-9]?)?(?:[ \t]+(?:#[^\r\n]*)?)?\r?""")
    }
}
