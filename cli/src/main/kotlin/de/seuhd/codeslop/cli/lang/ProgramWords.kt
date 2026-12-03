package de.seuhd.codeslop.cli.lang

/**
 * A program of another language in a shell script, such as the awk program of `awk '{ print $1 }'`. [span] holds the
 * text of the program: the text between the quotes of its string, or the body of its heredoc.
 */
data class EmbeddedProgram(
    val language: LanguageAdapter,
    val span: Span
)

internal class ProgramWords(
    private val text: String,
    private val programs: MutableList<EmbeddedProgram>
) {
    private class Word(
        val start: Int
    ) {
        var end = start
        var content: Span? = null
        var plain = true
        var heredoc: Heredoc? = null
    }

    private val words = mutableListOf<Word>()
    private var word: Word? = null

    fun char(
        at: Int,
        end: Int = at + 1
    ) {
        val current = word ?: Word(at).also { word = it }
        current.content = null
        current.plain = current.plain && (at until minOf(end, text.length)).none { text[it] in QUOTES }
        current.end = end
    }

    fun quoted(
        start: Int,
        content: Span?,
        end: Int
    ) {
        val opens = word == null
        val current = word ?: Word(start).also { word = it }
        current.content = content.takeIf { opens }
        current.plain = false
        current.end = end
    }

    fun escape(at: Int) {
        if (text.getOrNull(at + 1) == '\n') space() else char(at, at + 2)
    }

    fun symbol(at: Int) {
        val c = text[at]
        val before = text.getOrNull(at - 1)
        val redirected =
            (c == '&' && (before == '>' || before == '<' || text.getOrNull(at + 1) == '>')) ||
                (c == '|' && before == '>')
        when {
            c == ' ' || c == '\t' -> space()
            c == '>' -> redirection(at)
            c in SEPARATORS && !redirected -> end()
            else -> char(at)
        }
    }

    fun redirection(
        at: Int,
        end: Int = at + 1
    ) {
        if (!number(at) && text.getOrNull(at - 1)?.let { it in OPERATOR_CHARS } != true) space()
        char(at, end)
    }

    fun heredoc(
        start: Int,
        end: Int,
        heredoc: Heredoc
    ) {
        val descriptor = number(start)
        if (descriptor) word = null else space()
        words += Word(start).also { it.end = end }.also { if (!descriptor) it.heredoc = heredoc }
    }

    fun space() {
        word?.let { words += it }
        word = null
    }

    fun end() {
        space()
        val interpreter = words.indexOfFirst { interpreter(it) != null }
        if (interpreter >= 0) {
            val language = checkNotNull(interpreter(words[interpreter]))
            val arguments = arguments(words.drop(interpreter + 1))
            val found = checkNotNull(language.programs).find(arguments.map { text.substring(it.start, it.end) })
            found.words.mapNotNullTo(programs) {
                arguments[it].content?.let { span ->
                    EmbeddedProgram(language, span)
                }
            }
            if (found.stdin) words.firstNotNullOfOrNull { it.heredoc }?.program = language
        }
        words.clear()
    }

    private fun number(at: Int): Boolean {
        val current = word ?: return false
        return current.plain && current.end == at && (current.start until current.end).all { text[it].isDigit() }
    }

    private fun interpreter(word: Word): LanguageAdapter? =
        if (word.plain) INTERPRETERS[text.substring(word.start, word.end).substringAfterLast('/')] else null

    private fun arguments(words: List<Word>): List<Word> {
        val arguments = mutableListOf<Word>()
        var target = false
        for (word in words) {
            val source = text.substring(word.start, word.end)
            val redirection = word.heredoc != null || REDIRECTION.containsMatchIn(source)
            if (!redirection && !target) arguments += word
            target = !target && redirection && OPERATOR.matches(source)
        }
        return arguments
    }

    private companion object {
        const val QUOTES = "'\"$`\\"
        const val OPERATOR_CHARS = "<>&"
        const val SEPARATORS = ";|&()"
        private val REDIRECTION = Regex("""^\d*(?:&>|[<>])""")
        private val OPERATOR = Regex("""^\d*(?:&>>?|<<<|<>|>>|>\||<&|>&|<|>)$""")
        private val INTERPRETERS: Map<String, LanguageAdapter> by lazy {
            Languages.all
                .filter { it.programs != null }
                .flatMap { language -> language.interpreters.map { it to language } }
                .toMap()
        }
    }
}
