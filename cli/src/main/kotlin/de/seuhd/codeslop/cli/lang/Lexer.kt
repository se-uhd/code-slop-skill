package de.seuhd.codeslop.cli.lang

/**
 * Blanks out the comments and the contents of the string literals of a source file by the [Syntax] of its language.
 * It does not parse anything else, so a rule that needs the structure of the code matches brackets in the result. The
 * code of an interpolation of a template stays code, and each literal part of the template is a string literal. In a
 * file with an extension that `jsx` lists, a `<` and a name where an expression starts open a JSX element. Its text is
 * blanked, the strings of its attributes are string literals, and its expressions in braces are code. A `<` that opens
 * no valid element, such as the generic `<T,>(x) =>` or text with `>` or `}`, stays a symbol.
 */
object Lexer {
    /**
     * The output of the lexer. [unquoted] holds the string literals that no quote opens, such as the bodies of the
     * heredocs of a shell script, each a string token of its whole text. [patterns] holds the patterns of the clauses
     * of the `case` statements of a shell script, each with its `)`, after which a command starts. A bracket of a
     * pattern is no bracket of the code, so [code] blanks it. [programs] holds the programs of other languages in the
     * strings and heredocs of a shell script.
     */
    class Result(
        val code: String,
        val comments: List<Span>,
        val strings: List<Span>,
        val parts: List<TemplatePart> = emptyList(),
        val unquoted: List<Span> = emptyList(),
        val patterns: List<Span> = emptyList(),
        val programs: List<EmbeddedProgram> = emptyList()
    )

    fun lex(
        text: String,
        syntax: Syntax,
        path: String = ""
    ): Result =
        when (syntax) {
            is Syntax.CLike -> CLexer(text, syntax, path.substringAfterLast('.', "").lowercase() in syntax.jsx).run()
            Syntax.Shell -> ShellLexer(text).run()
            Syntax.Yaml -> YamlLexer(text).run()
        }
}

/**
 * A literal part of a string template with interpolations, such as `"a ${` and `} b"` of `"a ${x} b"`. [token] spans
 * the part with the delimiters that its string token holds, and [content] its text. The parts of one template share
 * [template], the text of the template between its quotes.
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

    /** The end of the text that the lexer reads, such as the end of the heredoc body whose substitutions it reads. */
    var limit = text.length

    /** Blanks the text from [start] to [end], such as the text of a JSX element, which is no string literal. */
    fun hide(
        start: Int,
        end: Int
    ) {
        for (i in start until end) if (code[i] != '\n') code[i] = ' '
    }

    /** Runs [read], and when it fails, undoes what it read and goes on after the first character. */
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
     * Records the literal that opens at [open], with its text from [contentStart] to [contentEnd] and its last
     * delimiter up to [tokenEnd]. Between its [interpolations], each literal part is a string of its own, and the code
     * of an interpolation stays code. The delimiters of an interpolation are blanked as part of the string.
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
        for ((index, opening) in opens.withIndex()) {
            val (tokenStart, start) = opening
            val (end, content) = closes[index]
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
        val end = closingQuote(text, contentStart, form, limit)
        string(contentStart, end, form.literal)
        pos = minOf(end + form.close.length, limit)
    }

    fun result(
        unquoted: List<Span> = emptyList(),
        patterns: List<Span> = emptyList(),
        programs: List<EmbeddedProgram> = emptyList()
    ): Lexer.Result =
        Lexer.Result(
            code.toString(),
            comments,
            strings.sortedBy { it.start },
            parts,
            unquoted,
            patterns.sortedBy { it.start },
            programs.sortedBy { it.span.start }
        )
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
            block != null && text.startsWith(block.first, pos) -> blockComment(block)
            lineComment() -> commentAt()
            heredocs?.token() == true -> Unit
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

    private fun lineComment(): Boolean =
        syntax.lineComments.any { text.startsWith(it, pos) } &&
            (!syntax.lineStartComments || text.substring(text.lastIndexOf('\n', pos - 1) + 1, pos).isBlank()) &&
            !(syntax.escapedComments && text.getOrNull(pos - 1) == '\\')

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

    private fun regexStarts(): Boolean =
        when (val previous = previousCode()) {
            null -> true
            in POSTFIX if postfix(code, previousOffset(pos)) -> false
            else -> previous in REGEX_AFTER || previousWord() in REGEX_KEYWORDS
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

    /** Reads a doubled bracket, a field, or an escape at the position as a format string does, or gives false. */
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
        val (open, close) = interpolation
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

private fun closingQuote(
    text: String,
    from: Int,
    form: StringForm,
    limit: Int
): Int {
    var i = from
    while (i < limit && !text.startsWith(form.close, i)) {
        if (!form.multiLine && text[i] == '\n') return i
        i += if (form.escapes && text[i] == '\\') 2 else 1
    }
    return minOf(lastOfRun(text, i, form), limit)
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

private fun commentStarts(
    text: String,
    at: Int
): Boolean = at == 0 || text[at - 1].isWhitespace() || text[at - 1] == ';'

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

internal class Heredoc(
    private val delimiter: String,
    private val tabs: Boolean,
    val expands: Boolean
) {
    var program: LanguageAdapter? = null

    fun closes(line: String): Boolean = (if (tabs) line.trimStart('\t') else line) == delimiter
}

private class Heredocs(
    private val lexer: BaseLexer,
    private val substitutions: (() -> List<Interpolation>)? = null,
    /** Gets each heredoc with its body when the body ends, such as to record a program of another language in it. */
    private val closed: (Heredoc, Span) -> Unit = { _, _ -> }
) {
    private val text = lexer.text
    private val pending = ArrayDeque<Heredoc>()
    val bodies = mutableListOf<Span>()

    /**
     * Opens the heredoc of `<<WORD` at [at], and gives the position after it, or after a here-string `<<<`. Gives null
     * where neither starts. Without [substitutions], each body is a string, as in a Dockerfile.
     */
    fun open(at: Int): Int? {
        val match = HEREDOC.matchAt(text, at)
        return when {
            text.startsWith(HERE_STRING, at) -> {
                at + HERE_STRING.length
            }

            match != null -> {
                open(match)
                match.range.last + 1
            }

            else -> {
                null
            }
        }
    }

    /** Opens the heredoc of the operator that [match] of [HEREDOC] found, and gives it. */
    fun open(match: MatchResult): Heredoc {
        val delimiter = match.groups["delimiter"]?.value.orEmpty()
        val expands = match.groups["escape"]?.value == "" && match.groups["quote"]?.value == ""
        return Heredoc(delimiter, match.groups["tabs"]?.value == "-", expands).also { pending.addLast(it) }
    }

    /**
     * Reads a heredoc operator, or the bodies of the heredocs that its line opened at the line break, where the lexer
     * of a language with C-like comments stands, and gives whether it read one.
     */
    fun token(): Boolean {
        val at = lexer.pos
        when {
            text.startsWith("<<", at) -> lexer.pos = open(at) ?: (at + 1)
            text[at] == '\n' -> read()
            else -> return false
        }
        return true
    }

    /** Reads the bodies of the heredocs that the line before opened, from the line break at the position. */
    fun read() {
        lexer.pos++
        while (pending.isNotEmpty()) {
            val heredoc = pending.removeFirst()
            val start = lexer.pos
            while (lexer.pos < lexer.limit && !heredoc.closes(text.substring(lexer.pos, lexer.lineEnd(lexer.pos)))) {
                lexer.pos = lexer.lineEnd(lexer.pos) + 1
            }
            val end = minOf(lexer.pos, lexer.limit)
            val expand = substitutions
            if (heredoc.expands && expand != null) body(start, end, expand) else lexer.string(start, end)
            bodies += Span(start, end)
            closed(heredoc, Span(start, end))
            lexer.pos = minOf(lexer.lineEnd(end) + 1, lexer.limit)
        }
    }

    private fun body(
        start: Int,
        end: Int,
        expand: () -> List<Interpolation>
    ) {
        val later = pending.toList()
        val outer = lexer.limit
        pending.clear()
        lexer.limit = end
        lexer.pos = start
        val interpolations = expand()
        pending.clear()
        pending.addAll(later)
        lexer.limit = outer
        lexer.literal(start, start, end, end, interpolations)
    }

    companion object {
        const val HERE_STRING = "<<<"
        val HEREDOC =
            Regex("""<<(?<tabs>-?)[ \t]*(?<escape>\\?)(?<quote>['"]?)(?<delimiter>[A-Za-z_]\w*)\k<quote>""")
    }
}

private class CaseStatements(
    private val lexer: ShellLexer
) {
    private enum class Place { SUBJECT, PATTERN, IN_PATTERN, CLAUSE }

    private val text = lexer.text
    private val open = ArrayDeque<Place>()
    private var start = 0
    private var depth = 0

    /**
     * Reads `case` where a command starts, `in`, `esac`, or the `;;`, `;&`, or `;;&` after a clause, and gives whether
     * it read one. It also reads and blanks the `(` and `)` of a pattern, which ends at a `)` outside brackets.
     */
    fun read(): Boolean =
        when (open.lastOrNull()) {
            null -> word("case", ::command).also { if (it) open += Place.SUBJECT }
            Place.SUBJECT -> word("in") { text[lexer.pos - 1].isWhitespace() }.also { if (it) next() }
            Place.PATTERN -> pattern()
            Place.IN_PATTERN -> inPattern()
            Place.CLAUSE -> clause()
        }

    private fun pattern(): Boolean {
        val c = text[lexer.pos]
        val comment = c == '#' && commentStarts(text, lexer.pos)
        return when {
            c.isWhitespace() || comment || c == ')' -> false
            word("esac") { true } -> true.also { open.removeLast() }
            else -> opening(c)
        }
    }

    private fun opening(c: Char): Boolean {
        start = lexer.pos
        depth = 0
        open[open.lastIndex] = Place.IN_PATTERN
        if (c == '(') lexer.hide(lexer.pos, ++lexer.pos)
        return c == '('
    }

    private fun inPattern(): Boolean {
        when (text[lexer.pos]) {
            '\n' -> open.removeLast()
            '(' -> if (!text.startsWith("((", lexer.pos)) depth++
            ')' -> if (depth > 0) depth-- else return closing()
        }
        return false
    }

    private fun closing(): Boolean {
        lexer.hide(lexer.pos, ++lexer.pos)
        lexer.patterns += Span(start, lexer.pos)
        open[open.lastIndex] = Place.CLAUSE
        return true
    }

    private fun clause(): Boolean {
        val end = TERMINATORS.firstOrNull { text.startsWith(it, lexer.pos) }
        return when {
            end != null -> true.also { lexer.pos += end.length }.also { next() }
            word("case", ::command) -> true.also { open += Place.SUBJECT }
            word("esac", ::command) -> true.also { open.removeLast() }
            else -> false
        }
    }

    private fun next() {
        open[open.lastIndex] = Place.PATTERN
    }

    private fun word(
        keyword: String,
        allowed: () -> Boolean
    ): Boolean {
        val after = text.getOrNull(lexer.pos + keyword.length)
        val ends = after == null || after.isWhitespace() || after in WORD_END
        val found = text.startsWith(keyword, lexer.pos) && ends && allowed()
        if (found) lexer.pos += keyword.length
        return found
    }

    private fun command(): Boolean {
        var before = lexer.pos - 1
        while (before >= 0 && (text[before] == ' ' || text[before] == '\t')) before--
        var first = before
        while (first >= 0 && text[first].isLetter()) first--
        val word = text.substring(first + 1, before + 1)
        val alone = first < 0 || !(text[first].isLetterOrDigit() || text[first] == '_')
        return before < 0 || text[before] in COMMAND_AFTER || (alone && word in KEYWORDS)
    }

    private companion object {
        private val TERMINATORS = listOf(";;&", ";;", ";&")
        const val WORD_END = ";)|&"
        const val COMMAND_AFTER = "\n;&|(){!"
        private val KEYWORDS = setOf("then", "do", "else", "if", "elif", "while", "until", "time")
    }
}

private class ShellLexer(
    text: String
) : BaseLexer(text) {
    private val single = StringForm("'", escapes = false, multiLine = true)
    private val ansiC = StringForm("'", multiLine = true)
    private val heredocs =
        Heredocs(this, substitutions = { substitutions { false } }) { heredoc, body ->
            heredoc.program?.let { programs += EmbeddedProgram(it, body) }
        }
    val patterns = mutableListOf<Span>()
    val programs = mutableListOf<EmbeddedProgram>()

    fun run(): Lexer.Result {
        code(null)
        return result(heredocs.bodies, patterns, programs)
    }

    private fun code(stop: Char?) {
        val cases = CaseStatements(this)
        val words = ProgramWords(text, programs)
        var depth = 0
        var open = true
        while (open && pos < limit) {
            when {
                cases.read() -> words.end()
                text[pos] == stop && depth == 0 -> open = false
                else -> depth += token(stop, words)
            }
        }
        words.end()
    }

    private fun token(
        stop: Char?,
        words: ProgramWords
    ): Int {
        val c = text[pos]
        val start = pos
        when {
            c == '\n' -> {
                words.end()
                heredocs.read()
            }

            c == '#' && commentStarts(text, pos) -> {
                words.space()
                lineComment()
            }

            c == '$' || c == '\'' || c == '"' -> {
                words.quoted(start, quote(c), pos)
            }

            c == '\\' -> {
                words.escape(pos)
                pos += 2
            }

            text.startsWith("((", pos) -> {
                arithmetic()
                words.char(start, pos)
            }

            c == '<' -> {
                redirection(words)
            }

            else -> {
                return step(c, stop, words)
            }
        }
        return 0
    }

    private fun step(
        c: Char,
        stop: Char?,
        words: ProgramWords
    ): Int {
        words.symbol(pos)
        pos++
        return when {
            stop != ')' -> 0
            c == '(' -> 1
            c == ')' -> -1
            else -> 0
        }
    }

    private fun lineComment() {
        val end = lineEnd(pos)
        comment(pos, end)
        pos = end
    }

    private fun quote(c: Char): Span? {
        val start = pos
        val open =
            when (c) {
                '\'' -> 1
                '$' -> if (text.startsWith("'", pos + 1)) 2 else 0
                else -> 0
            }
        return when {
            c == '"' -> {
                doubleQuoted()
            }

            open == 0 -> {
                pos++
                null
            }

            else -> {
                pos += open - 1
                quoted(if (open == 1) single else ansiC)
                Span(start + open, if (pos > start + open && text[pos - 1] == '\'') pos - 1 else pos)
            }
        }
    }

    private fun doubleQuoted(): Span? {
        val open = pos
        val contentStart = pos + 1
        pos = contentStart
        val interpolations = substitutions { text[pos] == '"' }
        val end = minOf(pos, limit)
        val tokenEnd = minOf(end + 1, limit)
        literal(open, contentStart, end, tokenEnd, interpolations)
        pos = tokenEnd
        return Span(contentStart, end).takeIf { interpolations.isEmpty() }
    }

    fun substitutions(ends: () -> Boolean): List<Interpolation> {
        val interpolations = mutableListOf<Interpolation>()
        while (pos < limit && !ends()) {
            when {
                text.startsWith("$(", pos) -> interpolations += substitution(2, ')')
                text[pos] == '`' -> interpolations += substitution(1, '`')
                text[pos] == '\\' -> pos += 2
                else -> pos++
            }
        }
        return interpolations
    }

    private fun substitution(
        marker: Int,
        stop: Char
    ): Interpolation {
        val start = pos
        pos += marker
        code(stop)
        pos = minOf(pos + 1, limit)
        return Interpolation(start, start, pos, pos)
    }

    private fun arithmetic() {
        var depth = 0
        while (pos < limit) {
            when (text[pos]) {
                '(' -> depth++
                ')' -> depth--
            }
            pos++
            if (depth == 0) return
        }
    }

    private fun redirection(words: ProgramWords) {
        val match = Heredocs.HEREDOC.matchAt(text, pos)
        val start = pos
        when {
            text.startsWith(Heredocs.HERE_STRING, pos) -> {
                pos += Heredocs.HERE_STRING.length
                words.redirection(start, pos)
            }

            match != null -> {
                pos = match.range.last + 1
                words.heredoc(start, pos, heredocs.open(match))
            }

            else -> {
                words.redirection(pos)
                pos++
            }
        }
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
