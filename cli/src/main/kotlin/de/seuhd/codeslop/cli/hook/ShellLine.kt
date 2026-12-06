package de.seuhd.codeslop.cli.hook

import java.nio.file.Path

internal class ShellFiles(
    private val source: (String) -> String?
) {
    private val written = mutableMapOf<String, () -> String?>()
    private val reading = mutableSetOf<String>()

    /**
     * The text of the file [name], which is what the line writes into it, or else the file of the source. It is null
     * when the line writes the file twice, appends to it, or reads it while it writes it.
     */
    fun read(name: String): String? {
        val key = key(name)
        val text = written[key] ?: return source(name)
        return if (reading.add(key)) text().also { reading.remove(key) } else null
    }

    /** Records that the line writes the text of [text] into the file [name], or appends it with [append]. */
    fun write(
        name: String,
        append: Boolean,
        text: () -> String?
    ) {
        val key = key(name)
        written[key] = if (append || key in written) ({ null }) else text
    }

    /** Records the files that [words], a command of `tee`, writes with the [text] of its standard input. */
    fun tee(
        words: List<String>,
        text: () -> String?
    ) {
        val append = words.any { it == "-a" || it == "--append" }
        words.drop(1).filterNot { it.startsWith("-") }.forEach { write(it, append, text) }
    }

    private fun key(name: String): String = runCatching { Path.of(name).normalize().toString() }.getOrDefault(name)
}

internal class ShellLine private constructor(
    text: String,
    private val files: ShellFiles,
    parent: ShellLine?
) {
    constructor(text: String, read: (String) -> String?) : this(text, ShellFiles(read), null)

    constructor(text: String, files: ShellFiles) : this(text, files, null)

    /**
     * A simple command: its [words], its standard input or null, the operator after it, and the [files] it reads.
     * [environment] holds the changes of the environment before its name, such as `X=1` or `-u X` of `env`. [depth] is
     * the count of the subshells around it, and [writes] says whether it redirects its output into a file.
     */
    data class Command(
        val words: List<String>,
        val stdin: String?,
        val operator: String?,
        val files: ShellFiles,
        val environment: List<String> = emptyList(),
        val depth: Int = 0,
        val writes: Boolean = false
    ) {
        /** The name of the command without its directory and without leading assignments, such as `gh`. */
        val name: String
            get() = words.firstOrNull { !ASSIGNMENT.matches(it) }?.substringAfterLast('/').orEmpty()

        /** The words after the name. */
        val arguments: List<String>
            get() = words.dropWhile { ASSIGNMENT.matches(it) }.drop(1)

        /** The text of the file [name] of an option, with `-`, `/dev/stdin`, and `/dev/fd/0` for the standard input. */
        fun file(name: String): String? = if (name == "-" || name in STDIN) stdin else files.read(name)

        /** What a message calls the file [name] of an option that code-slop cannot read. */
        fun source(name: String): String = if (name == "-" || name in STDIN) "the standard input" else "the file $name"
    }

    private class Builder(
        val depth: Int = 0
    ) {
        val words = mutableListOf<String>()
        var stdin: String? = null
        var operator: String? = null
        var pipedFrom: Builder? = null
        var writes = false
    }

    private fun build(builder: Builder): Command =
        Command(
            builder.words.toList(),
            builder.stdin ?: builder.pipedFrom?.let { ShellOutput.of(build(it)) },
            builder.operator,
            files,
            depth = builder.depth,
            writes = builder.writes
        )

    private class Heredoc(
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
            backtick = { inner -> ShellLine(inner, files, this).substituted() },
            process = { input -> substitute(input) }
        )
    private val pending = mutableListOf<Heredoc>()

    private val all: MutableList<Builder> = parent?.all ?: mutableListOf()
    private var processes = 0

    /**
     * The commands of the line in their order, also those of a subshell, a group, a command substitution, and a process
     * substitution.
     */
    fun commands(): List<Command> {
        Parse(nested = false).run()
        return all.map(::build)
    }

    private fun substituted(): String = substitution(Parse(nested = false).run())

    private inner class Parse(
        private val nested: Boolean
    ) {
        private val commands = mutableListOf<Builder>()
        private var depth = if (nested) 1 else 0
        private var current = Builder(depth)
        private var word: StringBuilder? = null

        fun run(): List<Builder> {
            while (!cursor.atEnd) {
                if (!step(cursor.peek())) return commands
            }
            endCommand(null)
            return commands
        }

        private fun step(c: Char): Boolean {
            when {
                c in BLANKS -> blank()
                c == '\n' -> newline()
                c == '#' && word == null -> cursor.pos = cursor.lineEnd()
                cursor.skip("\\\n") -> Unit
                closes(c) -> return false.also { endCommand(null) }
                cursor.atRedirection() -> redirection()
                c in "();&|" -> separator(c)
                else -> word = (word ?: StringBuilder()).append(words.part())
            }
            return true
        }

        private fun closes(c: Char): Boolean =
            (c == ')' && nested && depth == 1).also { closing -> if (closing) cursor.pos++ }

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
            val descriptor = word?.takeIf { text -> text.all(Char::isDigit) }?.toString()
            if (descriptor != null) word = null
            endWord()
            redirect(current, descriptor)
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
            if (current.words.isNotEmpty()) {
                commands += current
                all += current
                val built = current
                val named = built.words.dropWhile(ASSIGNMENT::matches)
                if (named.firstOrNull()?.substringAfterLast('/') == "tee") files.tee(named) { build(built).stdin }
            }
            val next = Builder(depth)
            if (operator == "|" || operator == "|&") next.pipedFrom = current.takeIf { it.words.isNotEmpty() }
            current = next
        }
    }

    private fun redirect(
        command: Builder,
        descriptor: String?
    ) {
        when {
            cursor.skip(HERE_STRING) -> command.stdin = words.next()?.let { it + "\n" }
            cursor.skip(HEREDOC) -> heredoc(command)
            cursor.skipInput() -> command.stdin = words.next()?.let(files::read)
            else -> write(command, descriptor)
        }
    }

    private fun heredoc(command: Builder) {
        val stripTabs = cursor.skip("-")
        val start = cursor.pos
        val delimiter = words.next().orEmpty()
        val literal = cursor.text.substring(start, cursor.pos).any { it == '\'' || it == '"' || it == '\\' }
        pending += Heredoc(command, delimiter, literal, stripTabs)
    }

    private fun write(
        command: Builder,
        descriptor: String?
    ) {
        val start = cursor.pos
        while (!cursor.atEnd && cursor.peek() in "<>&|") cursor.pos++
        val operator = cursor.text.substring(start, cursor.pos)
        val target = words.next()
        val duplicate = operator.endsWith("&") && target?.all { it.isDigit() || it == '-' } != false
        val output = descriptor == null || descriptor == "1" || operator.startsWith("&")
        if (target != null && '>' in operator && !duplicate) {
            command.writes = command.writes || target != "/dev/null"
            files.write(target, append = ">>" in operator) { if (output) ShellOutput.of(build(command)) else null }
        }
    }

    private fun substitute(input: Boolean): String {
        val commands = Parse(nested = true).run()
        val name = "/dev/fd/${FIRST_PROCESS_FD - processes++}"
        files.write(name, append = false) { if (input) output(commands) else null }
        return name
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

    private fun output(commands: List<Builder>): String? {
        val outputs = commands.filter { it.operator != "|" && it.operator != "|&" }.map { ShellOutput.of(build(it)) }
        return if (outputs.isEmpty() || null in outputs) null else outputs.joinToString("")
    }

    private fun substitution(commands: List<Builder>): String = output(commands)?.trimEnd('\n') ?: MARK

    companion object {
        /** The word that stands for an expansion that only a shell can evaluate, in the texts that the hook checks. */
        const val UNKNOWN = "X"

        /** The character that stands for an expansion in a word, which [shown] turns into [UNKNOWN]. */
        const val MARK = "\uE000"

        /** [text] with [UNKNOWN] for each expansion. */
        fun shown(text: String): String = text.replace(MARK, UNKNOWN)

        /** Whether [text] consists of expansions only, so that only a shell can resolve it. */
        fun unknown(text: String): Boolean = MARK in text && text.replace(MARK, "").isBlank()

        /** A word that assigns a variable, such as `GH_REPO=o/r`, before the name of a command. */
        val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")

        private val STDIN = setOf("/dev/stdin", "/dev/fd/0")
        private const val BLANKS = " \t"
        private const val HERE_STRING = "<<<"
        private const val HEREDOC = "<<"
        private const val FIRST_PROCESS_FD = 63
        private val EXPANSION =
            Regex($$"""\\[$`\\]|\$\([^)]*\)|\$\{[^}]*}|\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9?@*#!$-]|`[^`]*`""")

        private fun expand(body: String): String =
            EXPANSION.replace(body) { match ->
                val value = match.value
                if (value.startsWith("\\")) value.substring(1) else MARK
            }
    }
}

internal object ShellOutput {
    /** The output of [command] for `cat`, `echo`, `printf '%s'`, and `tee`, or null for every other command. */
    fun of(command: ShellLine.Command): String? {
        val args = command.arguments
        return when (command.name) {
            "cat" -> {
                args
                    .ifEmpty { listOf("-") }
                    .map { if (it == "-") command.stdin else command.files.read(it) }
                    .takeIf { parts -> parts.none { it == null } }
                    ?.joinToString("")
            }

            "echo" -> {
                val newline = args.firstOrNull() != "-n"
                args.dropWhile { it == "-n" || it == "-e" }.joinToString(" ") + if (newline) "\n" else ""
            }

            "printf" -> {
                args.takeIf { it.size >= 2 && it[0] in PRINTF_FORMATS }?.let {
                    val end = if (it[0] == "%s") "" else "\n"
                    it.drop(1).joinToString("") { arg -> arg + end }
                }
            }

            "tee" -> {
                command.stdin
            }

            else -> {
                null
            }
        }
    }

    private val PRINTF_FORMATS = setOf("%s", "%s\\n", "%s\n")
}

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

    /** Whether a redirection starts at the cursor, which a process substitution such as `<(cat a)` does not. */
    fun atRedirection(): Boolean = (peek() in "<>" || text.startsWith("&>", pos)) && !atProcess()

    /** Moves past the `<` of a redirection of the standard input from a file, and tells whether it did. */
    fun skipInput(): Boolean =
        (text.startsWith("<", pos) && text.getOrNull(pos + 1)?.let { it in ">&" } != true).also { if (it) pos++ }

    /** Whether a process substitution, `<(...)` or `>(...)`, starts at the cursor. */
    fun atProcess(): Boolean = text.startsWith("<(", pos) || text.startsWith(">(", pos)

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

internal class ShellWords(
    private val cursor: ShellCursor,
    private val nested: () -> String,
    private val backtick: (String) -> String,
    private val process: (Boolean) -> String
) {
    private val text get() = cursor.text

    /** The word after spaces, or null at the end of the line or before an operator. */
    fun next(): String? {
        cursor.skipSpaces()
        val word = StringBuilder()
        while (!cursor.atEnd && (cursor.peek() !in " \t\n;&|()<>" || cursor.atProcess())) word.append(part())
        return word.toString().takeIf { it.isNotEmpty() }
    }

    /**
     * One part of a word: a quoted string, an escaped character, an expansion, a process substitution, or a plain
     * character.
     */
    fun part(): String {
        val c = cursor.peek()
        if (cursor.atProcess()) {
            cursor.pos += 2
            return process(c == '<')
        }
        return when (c) {
            '\'' -> singleQuoted()
            '"' -> doubleQuoted()
            '\\' -> escaped()
            '$' -> dollar()
            '`' -> backticks()
            else -> c.toString().also { cursor.pos++ }
        }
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
            when (val c = cursor.peek()) {
                '\\' if text.getOrNull(cursor.pos + 1)?.let { it in "$`\"\\\n" } == true -> {
                    if (text[cursor.pos + 1] != '\n') out.append(text[cursor.pos + 1])
                    cursor.pos += 2
                }

                '$' -> {
                    out.append(dollar())
                }

                '`' -> {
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
                cursor.pos = closing("(", ")", start = 2)
                ShellLine.MARK
            }

            cursor.skip("$(") -> {
                nested()
            }

            cursor.skip($$"${") -> {
                cursor.pos = closing("{", "}")
                ShellLine.MARK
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
        return ShellLine.MARK
    }

    private fun closing(
        open: String,
        close: String,
        start: Int = 1
    ): Int {
        var depth = start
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
