package de.seuhd.codeslop.cli.lang

/**
 * The simple commands of the lines of a shell file, with the quoted words kept and the comments and the text of the
 * heredoc bodies removed. The command substitutions of a body stay, as words of its line. A line splits at `;`, `&&`,
 * `||`, `|`, and `&` outside quotes, `[[ ]]`, `(( ))`, and `$( )`.
 */
class ShellCommands(
    file: SourceFile
) {
    /** A simple command with the operator that follows it, or null at the end of the line. */
    data class Command(
        val words: List<String>,
        val operator: String?,
        /** The offset of the first word in the file. */
        val offset: Int,
        /** The offset after the last word in the file. */
        val end: Int,
        private val spans: List<IntRange> = emptyList()
    ) {
        private val command: List<String> get() = words.dropWhile { it == "!" || ASSIGNMENT.matches(it) }

        /** The name of the command, after `!` and assignments, such as `grep` in `! X=1 grep`. */
        val name: String get() = command.firstOrNull().orEmpty()

        val text: String get() = words.joinToString(" ")

        val arguments: List<String> get() = command.drop(1)

        /** The offsets of the [arguments] in the file, from the first character of each to the one after its last. */
        val argumentSpans: List<IntRange> get() = spans.drop(words.size - command.size + 1)
    }

    /** The text of each line without comments and the text of heredoc bodies. */
    val lines: List<String>

    private val starts: IntArray

    init {
        val text = StringBuilder(file.text)
        val parts = file.parts.groupBy { it.template }
        val spans = file.comments + file.unquoted.flatMap { body -> parts[body]?.map { it.token } ?: listOf(body) }
        for (span in spans) for (i in span.range) if (text[i] != '\n') text[i] = ' '
        lines = text.split('\n')
        starts = IntArray(lines.size)
        for (index in 1 until lines.size) starts[index] = starts[index - 1] + lines[index - 1].length + 1
    }

    /** The commands of [line], counted from 1. */
    fun commands(line: Int): List<Command> = Splitter(lines[line - 1], starts[line - 1]).run()

    private companion object {
        val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
    }
}

private class Splitter(
    private val line: String,
    private val base: Int
) {
    private val commands = mutableListOf<ShellCommands.Command>()
    private val words = mutableListOf<String>()
    private val spans = mutableListOf<IntRange>()
    private val word = StringBuilder()
    private var wordStart = -1
    private var firstOffset = -1
    private var lastEnd = -1
    private var quote: Char? = null
    private var depth = 0
    private var index = 0

    fun run(): List<ShellCommands.Command> {
        while (index < line.length) {
            val c = line[index]
            when {
                quote != null -> quoted(c)
                c == '\'' || c == '"' -> append(c.toString()).also { quote = c }
                OPENERS.any { line.startsWith(it, index) } -> append(line.substring(index, index + 2)).also { depth++ }
                depth > 0 -> nested(c)
                operator() != null -> split(operator()!!)
                c.isWhitespace() -> endWord()
                else -> append(c.toString())
            }
            index++
        }
        endCommand(null)
        return commands
    }

    private fun quoted(c: Char) {
        word.append(c)
        if (c == quote) {
            quote = null
        } else if (c == '\\' && quote == '"' && index + 1 < line.length) {
            word.append(line[++index])
        }
    }

    private fun nested(c: Char) {
        val closer = CLOSERS.firstOrNull { line.startsWith(it, index) }
        when {
            closer != null -> append(closer).also { depth-- }
            c == ')' -> append(")").also { depth-- }
            c.isWhitespace() -> endWord()
            else -> append(c.toString())
        }
    }

    private fun operator(): String? {
        val operator = OPERATORS.firstOrNull { line.startsWith(it, index) }
        val redirection = operator == "&" && (line.getOrNull(index - 1) == '>' || line.getOrNull(index + 1) == '>')
        return operator.takeIf { !redirection }
    }

    private fun split(operator: String) {
        endCommand(operator)
        index += operator.length - 1
    }

    private fun append(text: String) {
        if (word.isEmpty()) wordStart = index
        word.append(text)
        index += text.length - 1
    }

    private fun endWord() {
        if (word.isNotEmpty()) {
            words += word.toString()
            if (firstOffset < 0) firstOffset = base + wordStart
            lastEnd = base + minOf(index, line.length)
            spans += (base + wordStart) until lastEnd
        }
        word.clear()
    }

    private fun endCommand(operator: String?) {
        endWord()
        if (words.isNotEmpty()) {
            commands +=
                ShellCommands.Command(words.toList(), operator, firstOffset, lastEnd, spans.toList())
        }
        words.clear()
        spans.clear()
        firstOffset = -1
    }

    private companion object {
        private val OPERATORS = listOf("&&", "||", ";", "|", "&")
        private val OPENERS = listOf("[[", "((", "$(")
        private val CLOSERS = listOf("]]", "))")
    }
}
