package de.seuhd.codeslop.cli.lang

/**
 * The simple commands of the lines of a shell file, with the quoted words kept. Before the split, the comments, the
 * text of the heredoc bodies, and the text of the programs of other languages are removed, so that a line of an awk
 * program is no command. A word that holds a program keeps its text, such as the filter of `jq`. The command
 * substitutions of a body stay, as words of its line. A line splits at `;`, `&&`, `||`, `|`, and `&` outside
 * quotes, `[[ ]]`, `(( ))`, and `$( )`, and at the `;;`, `;&`, and `;;&` after a clause of a `case` statement. It also
 * splits at each pattern of a clause, such as `a | b)`, which is no word of a command.
 */
class ShellCommands(
    file: SourceFile
) {
    /** A simple command with the operator that follows it, or null at the end of the line and before a pattern. */
    data class Command(
        val words: List<String>,
        val operator: String?,
        /** The offset of the first word in the file. */
        val offset: Int,
        /** The offset after the last word in the file. */
        val end: Int,
        /** The offsets of the [words] in the file, from the first character of each to the one after its last. */
        val spans: List<IntRange> = emptyList()
    ) {
        private val command: List<String> get() = words.dropWhile { it == "!" || ASSIGNMENT.matches(it) }

        /** The name of the command, after `!` and assignments, such as `grep` in `! X=1 grep`. */
        val name: String get() = command.firstOrNull().orEmpty()

        val text: String get() = words.joinToString(" ")

        val arguments: List<String> get() = command.drop(1)

        /** The offset of the [name] in the file. */
        val nameOffset: Int get() = spans.getOrNull(words.size - command.size)?.first ?: offset

        /** The offsets of the [arguments] in the file, from the first character of each to the one after its last. */
        val argumentSpans: List<IntRange> get() = spans.drop(words.size - command.size + 1)
    }

    /** The text of each line without comments, the text of heredoc bodies, and the patterns of `case` statements. */
    val lines: List<String>

    private val starts: IntArray
    private val text: String
    private val patterns = file.patterns.mapTo(HashSet()) { it.start }
    private val source = file.text
    private val programs = file.embedded.map { it.span }.filterNot { it in file.unquoted }

    init {
        val text = StringBuilder(file.text)
        val parts = file.parts.groupBy { it.template }
        val blanked =
            buildList {
                addAll(file.comments)
                file.unquoted.forEach { body -> addAll(parts[body]?.map { it.token } ?: listOf(body)) }
                addAll(file.patterns)
                addAll(programs)
            }
        for (span in blanked) for (i in span.range) if (text[i] != '\n') text[i] = ' '
        lines = text.split('\n')
        this.text = text.toString()
        starts = IntArray(lines.size)
        for (index in 1 until lines.size) starts[index] = starts[index - 1] + lines[index - 1].length + 1
    }

    /** The commands of [line], counted from 1. */
    fun commands(line: Int): List<Command> = split(lines[line - 1], starts[line - 1])

    /**
     * The commands of the whole file outside the substitutions. A command goes on after a backslash at the end of a
     * line and in a quote or a substitution that spans lines, unless the quote or the substitution does not close.
     */
    val logical: List<Command> by lazy {
        generateSequence(logicalLine(0)) { logicalLine(it.last + 2) }
            .flatMap { split(text.substring(it), it.first) }
            .toList()
    }

    /** The commands of [logical], each before the commands of its command substitutions at any depth. */
    val all: List<Command> by lazy { buildList { logical.forEach { nested(it, this) } } }

    private fun nested(
        command: Command,
        found: MutableList<Command>
    ) {
        found += command
        substitutions(command.offset until command.end).forEach { nested(it, found) }
    }

    private fun logicalLine(start: Int): IntRange? {
        val end = closing(text, start, '\n', emptyMap())
        val lineEnd = text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length
        return if (start < text.length) start until (if (end < text.length) end else lineEnd) else null
    }

    /** The commands of the outermost command substitutions `$(...)` that start in the characters [range]. */
    fun substitutions(range: IntRange): List<Command> {
        val found = mutableListOf<Command>()
        var quote: Char? = null
        var index = range.first
        while (index < range.last) {
            val c = text[index]
            when {
                quote != '\'' && text.startsWith("$(", index) -> {
                    val close = minOf(closing(text, index + 2), range.last + 1)
                    found += split(text.substring(index + 2, close), index + 2)
                    index = close
                }

                quote != null -> {
                    if (c == quote) quote = null
                }

                c == '"' || c == '\'' -> {
                    quote = c
                }
            }
            index++
        }
        return found
    }

    private fun split(
        text: String,
        base: Int
    ): List<Command> = Splitter(text, base, patterns).run().map(::withPrograms)

    private fun withPrograms(command: Command): Command {
        val words =
            command.words.mapIndexed { index, word ->
                val span = command.spans.getOrNull(index)
                if (span != null && programs.any { it.start <= span.last && span.first < it.end }) {
                    source.substring(span.first, span.last + 1)
                } else {
                    word
                }
            }
        return command.copy(words = words)
    }

    private companion object {
        val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
    }
}

private val PARENTHESES = mapOf('(' to 1, ')' to -1)

private fun closing(
    text: String,
    from: Int,
    stop: Char = ')',
    levels: Map<Char, Int> = PARENTHESES
): Int {
    var depth = 1
    var quote: Char? = null
    var index = from
    while (index < text.length) {
        val c = text[index]
        when {
            quote != '\'' && text.startsWith("$(", index) -> index = closing(text, index + 2)
            quote != '\'' && c == '\\' -> index++
            quote != null -> if (c == quote) quote = null
            c == '"' || c == '\'' -> quote = c
            c == stop && depth == 1 -> return index
            else -> depth += levels[c] ?: 0
        }
        index++
    }
    return text.length
}

private class Splitter(
    private val line: String,
    private val base: Int,
    private val patterns: Set<Int>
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
                depth == 0 && base + index in patterns -> endCommand(null)
                opens(c) -> Unit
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

    private fun opens(c: Char): Boolean {
        val opener = OPENERS.firstOrNull { line.startsWith(it, index) }
        when {
            c == '\'' || c == '"' -> append(c.toString()).also { quote = c }
            c == '\\' && line.getOrNull(index + 1) == '\n' -> endWord().also { index++ }
            opener != null -> append(opener).also { depth++ }
            else -> return false
        }
        return true
    }

    private fun quoted(c: Char) {
        if (quote == '"' && line.startsWith("$(", index)) {
            val end = minOf(closing(line, index + 2) + 1, line.length)
            word.append(line, index, end)
            index = end - 1
            return
        }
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
        private val OPERATORS = listOf(";;&", ";;", ";&", "&&", "||", ";", "|", "&")
        private val OPENERS = listOf("[[", "((", "$(")
        private val CLOSERS = listOf("]]", "))")
    }
}
