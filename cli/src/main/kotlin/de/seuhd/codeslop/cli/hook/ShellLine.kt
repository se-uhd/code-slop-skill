package de.seuhd.codeslop.cli.hook

/**
 * The simple commands of a shell command line, parsed without running it: the words without quotes, and the standard
 * input from a heredoc, a here-string, a file, or a pipe from `cat`, `echo`, or `printf`. A substitution of these
 * commands gives what they print, as in `--body "$(cat <<'EOF' ... EOF)"`, and every other expansion stands as
 * [UNKNOWN]. [read] returns the text of a file by its path, so the parser reads files and never runs a command.
 */
internal class ShellLine(
    text: String,
    private val read: (String) -> String?
) {
    /** A simple command: its [words], the text of its standard input or null, and the operator after it. */
    data class Command(
        val words: List<String>,
        val stdin: String?,
        val operator: String?
    ) {
        /** The name of the command without its directory and without leading assignments, such as `gh`. */
        val name: String
            get() = words.firstOrNull { !ASSIGNMENT.matches(it) }?.substringAfterLast('/').orEmpty()

        /** The words after the name. */
        val arguments: List<String>
            get() = words.dropWhile { ASSIGNMENT.matches(it) }.drop(1)
    }

    private class Builder {
        val words = mutableListOf<String>()
        var stdin: String? = null
        var operator: String? = null
        var pipedFrom: Builder? = null
    }

    private fun build(builder: Builder): Command =
        Command(builder.words.toList(), builder.stdin ?: builder.pipedFrom?.let { output(build(it)) }, builder.operator)

    private inner class Heredoc(
        val command: Builder,
        val delimiter: String,
        val literal: Boolean,
        val stripTabs: Boolean
    )

    private val cursor = ShellCursor(text)
    private val words =
        ShellWords(
            cursor,
            nested = { substitution(Parse(nested = true).run()) },
            backtick = { inner -> ShellLine(inner, read).substituted() }
        )
    private val pending = mutableListOf<Heredoc>()

    /** The commands of the line in their order, also those of a subshell or a group. */
    fun commands(): List<Command> = Parse(nested = false).run().map(::build)

    private fun substituted(): String = substitution(Parse(nested = false).run())

    private inner class Parse(
        private val nested: Boolean
    ) {
        private val commands = mutableListOf<Builder>()
        private var current = Builder()
        private var word: StringBuilder? = null
        private var depth = 0

        fun run(): List<Builder> {
            while (!cursor.atEnd) {
                if (!step(cursor.peek())) return commands
            }
            endCommand(null)
            return commands
        }

        private fun step(c: Char): Boolean {
            when {
                c == ' ' || c == '\t' -> blank()
                c == '\n' -> newline()
                c == '#' && word == null -> cursor.pos = cursor.lineEnd()
                closes(c) -> return false.also { endCommand(null) }
                cursor.atRedirection() -> redirection()
                c in "();&|" -> separator(c)
                else -> word = (word ?: StringBuilder()).append(words.part())
            }
            return true
        }

        private fun closes(c: Char): Boolean =
            (c == ')' && nested && depth == 0).also { closing -> if (closing) cursor.pos++ }

        private fun blank() {
            endWord()
            cursor.pos++
        }

        private fun newline() {
            blank()
            endCommand(";")
            readHeredocs()
        }

        private fun redirection() {
            if (word?.all(Char::isDigit) == true) word = null
            endWord()
            redirect(current)
        }

        private fun separator(c: Char) {
            if (c == '(') depth++
            if (c == ')') depth--
            endCommand(cursor.operator())
        }

        private fun endWord() {
            word?.let { current.words += it.toString() }
            word = null
        }

        private fun endCommand(operator: String?) {
            endWord()
            current.operator = operator
            if (current.words.isNotEmpty()) commands += current
            val next = Builder()
            if (operator == "|" || operator == "|&") next.pipedFrom = current.takeIf { it.words.isNotEmpty() }
            current = next
        }
    }

    private fun redirect(command: Builder) {
        when {
            cursor.skip(HERE_STRING) -> {
                command.stdin = words.next()?.let { it + "\n" }
            }

            cursor.skip(HEREDOC) -> {
                val stripTabs = cursor.skip("-")
                cursor.skipSpaces()
                val start = cursor.pos
                val delimiter = words.next().orEmpty()
                val literal = cursor.text.substring(start, cursor.pos).any { it == '\'' || it == '"' || it == '\\' }
                pending += Heredoc(command, delimiter, literal, stripTabs)
            }

            cursor.skip("<") -> {
                command.stdin = words.next()?.let(read)
            }

            else -> {
                while (!cursor.atEnd && cursor.peek() in "<>&|") cursor.pos++
                words.next()
            }
        }
    }

    private fun readHeredocs() {
        for (heredoc in pending) {
            val body = StringBuilder()
            while (!cursor.atEnd) {
                val end = cursor.lineEnd()
                val line = cursor.text.substring(cursor.pos, end)
                cursor.pos = minOf(end + 1, cursor.text.length)
                val compared = if (heredoc.stripTabs) line.trimStart('\t') else line
                if (compared == heredoc.delimiter) break
                body.append(compared).append('\n')
            }
            heredoc.command.stdin = if (heredoc.literal) body.toString() else expand(body.toString())
        }
        pending.clear()
    }

    private fun substitution(commands: List<Builder>): String {
        val outputs = commands.filter { it.operator != "|" && it.operator != "|&" }.map { output(build(it)) }
        return if (outputs.isEmpty() || outputs.any { it == null }) UNKNOWN else outputs.joinToString("").trimEnd('\n')
    }

    private fun expand(body: String): String =
        EXPANSION.replace(body) { match ->
            val value = match.value
            if (value.startsWith("\\")) value.substring(1) else UNKNOWN
        }

    private fun output(command: Command): String? {
        val args = command.arguments
        return when (command.name) {
            "cat" -> {
                args
                    .ifEmpty { listOf("-") }
                    .map { if (it == "-") command.stdin else read(it) }
                    .takeIf { parts -> parts.none { it == null } }
                    ?.joinToString("")
            }

            "echo" -> {
                val newline = args.firstOrNull() != "-n"
                args.dropWhile { it == "-n" || it == "-e" }.joinToString(" ") + if (newline) "\n" else ""
            }

            "printf" -> {
                args.takeIf { it.size >= 2 && it[0] in PRINTF_FORMATS }?.let {
                    it.drop(1).joinToString("") + if (it[0] == "%s") "" else "\n"
                }
            }

            else -> {
                null
            }
        }
    }

    companion object {
        /** The word that stands for an expansion that only a shell can evaluate. */
        const val UNKNOWN = "X"

        private const val HERE_STRING = "<<<"
        private const val HEREDOC = "<<"
        private val PRINTF_FORMATS = setOf("%s", "%s\\n", "%s\n")
        private val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
        private val EXPANSION =
            Regex("""\\[${'$'}`\\]|\$\([^)]*\)|\$\{[^}]*}|\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9?@*#!$-]|`[^`]*`""")
    }
}

/** The position in the text of a command line, shared by the parser of the commands and the reader of the words. */
internal class ShellCursor(
    val text: String
) {
    var pos = 0

    val atEnd: Boolean get() = pos >= text.length

    fun peek(): Char = text[pos]

    /** Moves past [prefix] when the text continues with it, and tells whether it did. */
    fun skip(prefix: String): Boolean = text.startsWith(prefix, pos).also { if (it) pos += prefix.length }

    fun skipSpaces() {
        while (!atEnd && (peek() == ' ' || peek() == '\t')) pos++
    }

    /** The position of the end of the current line. */
    fun lineEnd(): Int = text.indexOf('\n', pos).let { if (it < 0) text.length else it }

    fun atRedirection(): Boolean = peek() == '<' || peek() == '>' || text.startsWith("&>", pos)

    /** The operator at the cursor, such as `&&` or `;`, which the cursor moves past. */
    fun operator(): String {
        val op = OPERATORS.firstOrNull { text.startsWith(it, pos) } ?: text[pos].toString()
        pos += op.length
        return op
    }

    private companion object {
        private val OPERATORS = listOf("&&", "||", ";;", "|&")
    }
}

/**
 * Reads the words of a command line at a [cursor]: quoted strings, escapes, and expansions. [nested] parses the
 * command substitution after `$(` up to its `)`, and [backtick] the text between two backticks.
 */
internal class ShellWords(
    private val cursor: ShellCursor,
    private val nested: () -> String,
    private val backtick: (String) -> String
) {
    private val text get() = cursor.text

    /** The word after spaces, or null at the end of the line or before an operator. */
    fun next(): String? {
        cursor.skipSpaces()
        val word = StringBuilder()
        while (!cursor.atEnd && cursor.peek() !in " \t\n;&|()<>") word.append(part())
        return word.toString().takeIf { it.isNotEmpty() }
    }

    /** One part of a word: a quoted string, an escaped character, an expansion, or a plain character. */
    fun part(): String =
        when (val c = cursor.peek()) {
            '\'' -> singleQuoted()
            '"' -> doubleQuoted()
            '\\' -> escaped()
            '$' -> dollar()
            '`' -> backticks()
            else -> c.toString().also { cursor.pos++ }
        }

    private fun singleQuoted(): String {
        val end = text.indexOf('\'', cursor.pos + 1).let { if (it < 0) text.length else it }
        return text.substring(cursor.pos + 1, end).also { cursor.pos = minOf(end + 1, text.length) }
    }

    private fun escaped(): String {
        val next = text.getOrNull(cursor.pos + 1)
        cursor.pos += 2
        return if (next == '\n' || next == null) "" else next.toString()
    }

    private fun doubleQuoted(): String {
        cursor.pos++
        val out = StringBuilder()
        while (!cursor.atEnd && cursor.peek() != '"') {
            val c = cursor.peek()
            when {
                c == '\\' && text.getOrNull(cursor.pos + 1)?.let { it in "$`\"\\\n" } == true -> {
                    if (text[cursor.pos + 1] != '\n') out.append(text[cursor.pos + 1])
                    cursor.pos += 2
                }

                c == '$' -> {
                    out.append(dollar())
                }

                c == '`' -> {
                    out.append(backticks())
                }

                else -> {
                    out.append(c)
                    cursor.pos++
                }
            }
        }
        cursor.pos++
        return out.toString()
    }

    private fun dollar(): String {
        val next = text.getOrNull(cursor.pos + 1)
        return when {
            next == '\'' -> {
                cursor.pos++
                ansiC()
            }

            cursor.skip("$((") -> {
                cursor.pos = closing("((", "))")
                ShellLine.UNKNOWN
            }

            cursor.skip("$(") -> {
                nested()
            }

            cursor.skip("\${") -> {
                cursor.pos = closing("{", "}")
                ShellLine.UNKNOWN
            }

            next != null && (next.isLetterOrDigit() || next in "_?@*#!$-") -> {
                parameter(next)
            }

            else -> {
                cursor.pos++
                "$"
            }
        }
    }

    private fun parameter(first: Char): String {
        cursor.pos += 2
        if (first.isLetter() || first == '_') {
            while (!cursor.atEnd && (cursor.peek().isLetterOrDigit() || cursor.peek() == '_')) cursor.pos++
        }
        return ShellLine.UNKNOWN
    }

    private fun closing(
        open: String,
        close: String
    ): Int {
        var depth = 1
        var at = cursor.pos
        while (at < text.length && depth > 0) {
            when {
                text.startsWith(close, at) -> {
                    depth--
                    at += close.length
                }

                text.startsWith(open, at) -> {
                    depth++
                    at += open.length
                }

                else -> {
                    at++
                }
            }
        }
        return at
    }

    private fun ansiC(): String {
        cursor.pos++
        val out = StringBuilder()
        while (!cursor.atEnd && cursor.peek() != '\'') {
            if (cursor.peek() == '\\' && cursor.pos + 1 < text.length) {
                out.append(ESCAPES[text[cursor.pos + 1]] ?: "\\${text[cursor.pos + 1]}")
                cursor.pos += 2
            } else {
                out.append(text[cursor.pos++])
            }
        }
        cursor.pos++
        return out.toString()
    }

    private fun backticks(): String {
        val start = ++cursor.pos
        while (!cursor.atEnd && cursor.peek() != '`') cursor.pos += if (cursor.peek() == '\\') 2 else 1
        val inner = text.substring(start, minOf(cursor.pos, text.length)).replace(Regex("""\\([`$\\])"""), "$1")
        cursor.pos++
        return backtick(inner)
    }

    private companion object {
        private val ESCAPES = mapOf('n' to "\n", 't' to "\t", '\\' to "\\", '\'' to "'", '"' to "\"", 'r' to "\r")
    }
}
