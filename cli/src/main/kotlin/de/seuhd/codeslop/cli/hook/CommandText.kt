package de.seuhd.codeslop.cli.hook

// ADR-015 the words of a shell command, read as text without a parser of the shell grammar. A part of the command ends
// at a line break or at a ;, &, or | outside quotes, blanks separate its words, and the word after a > is the target of
// an output redirection. A word loses its quotes and the backslashes that escape a character, and a # at the start of
// a word starts a comment up to the end of its line. With lines, each quote ends at the end of its line, so that an
// apostrophe in the body of a heredoc cannot hide the lines after it
internal object CommandText {
    // ADR-015 a part of a command: its words, the targets of its output redirections, and its text as written
    data class Part(
        val words: List<String>,
        val targets: List<String>,
        val text: String
    )

    // ADR-015 the parts of [command], without each backslash before a line break and that line break
    fun parts(
        command: String,
        lines: Boolean
    ): List<Part> = Reader(command.replace("\\\n", ""), lines).read()

    private val REDIRECTIONS = setOf('<', '>')

    private class Reader(
        private val text: String,
        private val lines: Boolean
    ) {
        private val parts = mutableListOf<Part>()
        private val words = mutableListOf<String>()
        private val targets = mutableListOf<String>()
        private val word = StringBuilder()
        private var started = false
        private var target = false
        private var start = 0
        private var at = 0

        fun read(): List<Part> {
            while (at < text.length) step(text[at])
            end()
            return parts
        }

        private fun step(char: Char) {
            when {
                separates(char) -> end().also { start = ++at }
                char in " \t&|" -> finish().also { at++ }
                char in REDIRECTIONS -> redirection(char == '>').also { at++ }
                char == '#' && !started -> at = text.indexOf('\n', at).takeIf { it >= 0 } ?: text.length
                else -> read(char)
            }
        }

        // ADR-015 a character of a word: a quote, a $ before a quote, which bash reads as $'...' or $"...", a
        // backslash, which keeps the character after it, or any other character
        private fun read(char: Char) {
            val dollar = char == '$' && (next() == '\'' || next() == '"')
            val quote = if (dollar) text[at + 1] else char
            val from = at + if (dollar) 2 else 1
            when {
                quote == '\'' -> quoted(from, quote, if (dollar) "'\\" else "")
                quote == '"' -> quoted(from, quote, "\"\\$`")
                char == '\\' -> append(text.getOrNull(at + 1)?.toString().orEmpty(), at + 2)
                else -> append(char.toString(), at + 1)
            }
        }

        // ADR-015 a line break, a ;, a | that follows no >, and a & that is no part of a redirection, such as >& or &>
        private fun separates(char: Char): Boolean =
            when (char) {
                '\n', ';' -> true
                '|' -> text.getOrNull(at - 1) != '>'
                '&' -> text.getOrNull(at - 1) !in REDIRECTIONS && next() != '>'
                else -> false
            }

        private fun next(): Char? = text.getOrNull(at + 1)

        private fun append(
            chars: String,
            to: Int
        ) {
            word.append(chars)
            started = started || chars.isNotEmpty()
            at = to
        }

        // ADR-015 a number right before a redirection names a file descriptor, as in 2>, and is no word
        private fun redirection(output: Boolean) {
            if (word.isNotEmpty() && word.all(Char::isDigit)) {
                word.setLength(0)
                started = false
            }
            finish()
            target = output
        }

        // ADR-015 a quoted text up to its [close], in which a backslash keeps the character after it when that is one
        // of [escapes]: none in '...', ", \, $, and the backtick in "...", and ' and \ in $'...'
        private fun quoted(
            from: Int,
            close: Char,
            escapes: String
        ) {
            var index = from
            while (!closes(index, close)) {
                val following = text.getOrNull(index + 1)
                if (text[index] == '\\' && following != null && following in escapes) {
                    word.append(following).also { index += 2 }
                } else {
                    word.append(text[index]).also { index++ }
                }
            }
            started = true
            at = if (text.getOrNull(index) == close) index + 1 else index
        }

        // ADR-015 whether a quoted text ends at [index]: at the end of the command, at its [close], or with lines at
        // the end of its line
        private fun closes(
            index: Int,
            close: Char
        ): Boolean {
            val char = text.getOrNull(index)
            return char == null || char == close || (lines && char == '\n')
        }

        private fun finish() {
            if (started) {
                (if (target) targets else words) += word.toString()
                target = false
            }
            word.setLength(0)
            started = false
        }

        private fun end() {
            finish()
            if (words.isNotEmpty() || targets.isNotEmpty()) {
                parts += Part(words.toList(), targets.toList(), text.substring(start, minOf(at, text.length)).trim())
            }
            words.clear()
            targets.clear()
            target = false
        }
    }
}
