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
    private inner class Word(
        private val start: Int
    ) {
        private var end = start
        var content: Span? = null
        var heredoc: Heredoc? = null
        val source: String get() = text.substring(start, end)

        fun extend(to: Int) {
            end = to
        }
    }

    private val words = mutableListOf<Word>()
    private var word: Word? = null

    fun char(
        at: Int,
        end: Int = at + 1
    ) {
        val current = word ?: Word(at).also { word = it }
        current.content = null
        current.extend(end)
    }

    fun quoted(
        start: Int,
        content: Span?,
        end: Int
    ) {
        val opens = word == null
        val current = word ?: Word(start).also { word = it }
        current.content = content.takeIf { opens }
        current.extend(end)
    }

    fun escape(at: Int) {
        if (text.getOrNull(at + 1) == '\n') space() else char(at, minOf(at + 2, text.length))
    }

    fun symbol(at: Int) {
        val c = text[at]
        val before = text.getOrElse(at - 1) { ' ' }
        val redirected = (c == '&' && (before in "<>" || text.getOrNull(at + 1) == '>')) || (c == '|' && before == '>')
        when (c) {
            ' ', '\t' -> space()
            '>' -> redirection(at)
            in SEPARATORS -> if (redirected) char(at) else end()
            else -> char(at)
        }
    }

    fun redirection(
        at: Int,
        end: Int = at + 1
    ) {
        if (!descriptor() && text.getOrElse(at - 1) { ' ' } !in OPERATOR_CHARS) space()
        char(at, end)
    }

    fun heredoc(
        start: Int,
        end: Int,
        heredoc: Heredoc
    ) {
        val stdin = !descriptor()
        redirection(start, end)
        if (stdin) word?.heredoc = heredoc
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
            val found = checkNotNull(language.programs).find(arguments.map { it.source })
            found.words.mapNotNullTo(programs) {
                arguments[it].content?.let { span ->
                    EmbeddedProgram(language, span)
                }
            }
            if (found.stdin) words.firstNotNullOfOrNull { it.heredoc }?.program = language
        }
        words.clear()
    }

    private fun descriptor(): Boolean = word?.source?.all(Char::isDigit) == true

    private fun interpreter(word: Word): LanguageAdapter? =
        INTERPRETERS[
            word.source
                .substringAfterLast('/')
                .removeSuffix("\"")
                .removePrefix("\\")
        ]

    private fun arguments(words: List<Word>): List<Word> {
        val arguments = mutableListOf<Word>()
        var target = false
        for (word in words) {
            val source = word.source
            val redirection = REDIRECTION.containsMatchIn(source)
            if (!redirection && !target) arguments += word
            target = !target && redirection && OPERATOR.matches(source)
        }
        return arguments
    }

    private companion object {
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
