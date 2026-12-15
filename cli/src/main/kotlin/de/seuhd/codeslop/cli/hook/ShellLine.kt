package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.lang.ShellHeads
import java.nio.file.Files
import java.nio.file.Path

// ADR-016 the files of a line for the parser. source gives the text of a file, or null for a file that it cannot read,
// such as one over the size limit
internal class ShellFiles(
    private val source: (String) -> String?,
    /** The directory of the line, or null when [source] resolves the names itself. */
    val start: Path? = null,
    val cdpath: Boolean = false,
    /** The directory with which the shell expands `~`. */
    val home: String = Posts.home(),
    /** Whether a path is a directory, by default in the file system. */
    val isDirectory: (Path) -> Boolean = { Files.isDirectory(it) }
) {
    /** A file that a command may run: its [Text] when a shell runs it, or why the parser does not read it. */
    sealed interface Script {
        /** The [text] of a file that a shell runs. */
        data class Text(
            val text: String
        ) : Script

        /** A file that no shell runs, such as a binary program. */
        data object OTHER : Script

        /** A file that the parser cannot read, such as one over the size limit. */
        data object MISSING : Script
    }

    private val written = mutableMapOf<String, () -> String?>()
    private val beingRead = mutableSetOf<String>()
    private val sources = HashMap<String, String?>()

    /**
     * Returns the text of the file [name] for a command that runs in [directory]: what the line writes into it, or
     * else the file content from the source, which it reads once for each path. Returns null when the line writes the
     * file twice, appends to it, or reads it while writing it, and for a relative name in an unknown directory.
     */
    fun read(
        name: String,
        directory: Path? = start
    ): String? {
        val key = key(name)
        val text = written[key] ?: return located(name, directory)?.let { sources.getOrPut(it) { source(it) } }
        return if (beingRead.add(key)) text().also { beingRead.remove(key) } else null
    }

    /**
     * The one function that decides whether [from] runs the file [name] as a shell script, in the way [run], by the
     * rule of [ScriptFiles.runs].
     */
    fun script(
        name: String,
        from: ShellLine.Command,
        run: ScriptFiles.Run
    ): Script {
        val text = if (name == "-" || name in ShellLine.STDIN) from.stdin else read(name, from.place())
        return when {
            text == null -> Script.MISSING
            ScriptFiles.runs(text, run) -> Script.Text(text)
            else -> Script.OTHER
        }
    }

    private fun located(
        name: String,
        directory: Path?
    ): String? =
        when {
            start == null -> name
            Posts.anchored(name) -> name
            else -> directory?.let { ShellDirectories.resolve(it, name, home) }?.toString()
        }

    /** Records that the line writes [text] into the file [name], or appends it when [append] is true. */
    fun write(
        name: String,
        append: Boolean,
        text: () -> String?
    ) {
        val key = key(name)
        written[key] = if (append || key in written) ({ null }) else text
    }

    /**
     * Records the files that the command [words] writes by the table of [FileWriters]. A file gets [stdin] when the
     * command writes its standard input into it, as tee does, and else a text that the parser does not read.
     */
    fun replace(
        words: List<String>,
        stdin: () -> String?
    ) {
        FileWriters.written(words).forEach { target ->
            val piped = target.source == "-" || target.source in ShellLine.STDIN
            write(target.file, target.partial, if (piped) stdin else ({ null }))
        }
    }

    private fun key(name: String): String = runCatching { Path.of(name).normalize().toString() }.getOrDefault(name)
}

internal class ShellLine private constructor(
    text: String,
    private val files: ShellFiles,
    parent: ShellLine?,
    start: Path?
) {
    constructor(text: String, read: (String) -> String?) : this(text, ShellFiles(read), null, null)

    constructor(text: String, files: ShellFiles, start: Path? = files.start) : this(text, files, null, start)

    // ADR-016 the directory of each raw command, so that a file that the command reads resolves where it runs
    private val tracker: ShellDirectories? =
        parent?.tracker ?: files.start?.let { ShellDirectories(start, files.cdpath, files.home, files.isDirectory) }

    /**
     * A simple command: its [words], [stdin], [operator], and the [files] it reads. [environment] holds the changes of
     * the environment before its name, such as `X=1` or `env -u X`. [subshells] counts the subshells around it.
     * [targets] are the files that its redirections write, and [moves] are the directory changes behind an unknown
     * directory.
     */
    data class Command(
        val words: List<String>,
        val stdin: String?,
        val operator: String?,
        val files: ShellFiles,
        val environment: List<String> = emptyList(),
        val subshells: Int = 0,
        val targets: List<String> = emptyList(),
        private val directory: Path? = null,
        val moves: List<ShellDirectories.Move> = emptyList()
    ) {
        /** The directory in which the command runs, or null when it is unknown. */
        fun place(): Path? = directory

        /** The name of the command without its directory and without leading assignments, such as `gh`. */
        val name: String
            get() = words.firstOrNull { !ASSIGNMENT.matches(it) }?.substringAfterLast('/').orEmpty()

        /** The words after the name. */
        val arguments: List<String>
            get() = words.dropWhile { ASSIGNMENT.matches(it) }.drop(1)

        /** The text of the file [name] of an option, with `-`, `/dev/stdin`, and `/dev/fd/0` for the standard input. */
        fun file(name: String): String? = if (name == "-" || name in STDIN) stdin else files.read(name, place())

        /** What a message calls the file [name] of an option that code-slop cannot read. */
        fun source(name: String): String = if (name == "-" || name in STDIN) "the standard input" else "the file $name"
    }

    private class Builder(
        val subshells: Int = 0
    ) {
        val words = mutableListOf<String>()
        var stdin: String? = null
        var operator: String? = null
        var pipedFrom: Builder? = null
        val targets = mutableListOf<String>()
        var directory: Path? = null
        var moves: List<ShellDirectories.Move> = emptyList()
    }

    private fun build(builder: Builder): Command =
        Command(
            builder.words.toList(),
            builder.stdin ?: builder.pipedFrom?.let { ShellOutput.of(build(it)) },
            builder.operator,
            files,
            subshells = builder.subshells,
            targets = builder.targets.toList(),
            directory = builder.directory,
            moves = builder.moves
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
            backtick = { inner -> ShellLine(inner, files, this, null).substituted() },
            process = { input -> substitute(input) }
        )
    private val pending = mutableListOf<Heredoc>()

    private val all: MutableList<Builder> = parent?.all ?: mutableListOf()
    private var processes = 0

    /**
     * Returns the commands of the line in order, including those in subshells, groups, command substitutions, and
     * process substitutions.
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
        private var subshells = if (nested) 1 else 0
        private var current = builder(subshells)
        private var word: StringBuilder? = null

        private fun builder(subshells: Int): Builder =
            Builder(subshells).also { builder ->
                builder.directory = tracker?.at(subshells)
                builder.moves = tracker?.lost.orEmpty()
            }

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
            (c == ')' && nested && subshells == 1).also { closing -> if (closing) cursor.pos++ }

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
            if (c == '(') subshells++
            if (c == ')' && subshells > (if (nested) 1 else 0)) subshells--
            endCommand(cursor.operator())
        }

        private fun endWord() {
            word?.let { current.words += it.toString() }
            word = null
        }

        // ADR-016 the tracker follows each command with its words after the leading keywords, such as then and time,
        // and each operator after a subshell
        private fun endCommand(operator: String?) {
            endWord()
            val built = current
            built.operator = operator
            val command = built.words.isNotEmpty() || built.targets.isNotEmpty()
            if (command) {
                commands += built
                all += built
                files.replace(built.words.dropWhile(ASSIGNMENT::matches)) { build(built).stdin }
            }
            val words = built.words.takeIf { command }?.let { it.drop(ShellHeads.length(it)) }
            tracker?.step(built.subshells, words, operator)
            val next = builder(subshells)
            if (operator == "|" || operator == "|&") next.pipedFrom = built.takeIf { it.words.isNotEmpty() }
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
            cursor.skipInput() -> command.stdin = words.next()?.let { files.read(it, command.directory) }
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
            command.targets += target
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
            heredoc.command.stdin =
                if (heredoc.literal) body.toString() else ShellLine(body.toString(), files, this, null).body()
        }
        pending.clear()
    }

    // ADR-016 the body of a heredoc with an unquoted delimiter, whose command substitutions join the line
    private fun body(): String = words.body()

    private fun output(commands: List<Builder>): String? {
        val outputs = commands.filter { it.operator != "|" && it.operator != "|&" }.map { ShellOutput.of(build(it)) }
        return if (outputs.isEmpty() || null in outputs) null else outputs.joinToString("")
    }

    private fun substitution(commands: List<Builder>): String = output(commands)?.trimEnd('\n') ?: MARK

    companion object {
        /** The placeholder for an expansion that only a shell can evaluate, in the texts that the hook checks. */
        const val UNKNOWN = "X"

        /** The character that stands for an expansion in a word, which [shown] turns into [UNKNOWN]. */
        const val MARK = "\uE000"

        /** Replaces each expansion in [text] with [UNKNOWN]. */
        fun shown(text: String): String = text.replace(MARK, UNKNOWN)

        /** Whether [text] consists of expansions only, so that only a shell can resolve it. */
        fun unknown(text: String): Boolean = MARK in text && text.replace(MARK, "").isBlank()

        /** A word that assigns a variable, such as `GH_REPO=o/r`, before the name of a command. */
        val ASSIGNMENT = ShellHeads.ASSIGNMENT

        /** The names of the standard input that a command can give for a file. */
        val STDIN = setOf("/dev/stdin", "/dev/fd/0")
        private const val BLANKS = " \t"
        private const val HERE_STRING = "<<<"
        private const val HEREDOC = "<<"
        private const val FIRST_PROCESS_FD = 63
    }
}

internal object ShellOutput {
    /**
     * The output of [command] for `cat`, `echo`, `printf '%s'`, `tee`, and `git rev-parse --show-toplevel`, or null for
     * every other command.
     */
    fun of(command: ShellLine.Command): String? {
        val args = command.arguments
        return when (command.name) {
            "cat" -> {
                args
                    .ifEmpty { listOf("-") }
                    .map { if (it == "-") command.stdin else command.files.read(it, command.place()) }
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

            "git" -> {
                toplevel(command)?.let { "$it\n" }
            }

            else -> {
                null
            }
        }
    }

    // ADR-016 the worktree that git rev-parse --show-toplevel prints in a known directory: the nearest directory with a
    // .git file or folder. A command in a Git directory gets none, since git prints none there
    private fun toplevel(command: ShellLine.Command): Path? {
        val place = command.place()?.takeIf { command.words.drop(1) == TOPLEVEL } ?: return null
        val start = place.toAbsolutePath().normalize()
        val root = generateSequence(start) { it.parent }.firstOrNull { Files.exists(it.resolve(GIT)) }
        return root?.takeUnless { start.startsWith(it.resolve(GIT)) }
    }

    private val PRINTF_FORMATS = setOf("%s", "%s\\n", "%s\n")
    private val TOPLEVEL = listOf("rev-parse", "--show-toplevel")
    private const val GIT = ".git"
}

internal class ShellCursor(
    val text: String
) {
    /** The position in [text], at most its end, also after an open quote or a backslash at the end. */
    var pos = 0
        set(value) {
            field = minOf(value, text.length)
        }

    val atEnd: Boolean get() = pos >= text.length

    fun peek(): Char = text[pos]

    /** Moves past [prefix] when the text continues with it, and returns whether it did. */
    fun skip(prefix: String): Boolean = text.startsWith(prefix, pos).also { if (it) pos += prefix.length }

    fun skipSpaces() {
        while (!atEnd && (peek() == ' ' || peek() == '\t')) pos++
    }

    /** The position of the end of the current line. */
    fun lineEnd(): Int = text.indexOf('\n', pos).let { if (it < 0) text.length else it }

    /** Whether a redirection starts at the cursor. A process substitution such as `<(cat a)` is not one. */
    fun atRedirection(): Boolean = (peek() in "<>" || text.startsWith("&>", pos)) && !atProcess()

    /** Moves past the `<` of an input redirection from a file, and returns whether it did. */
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

    /** The whole text as the body of a heredoc with an unquoted delimiter, with its expansions as bash reads them. */
    fun body(): String {
        val out = StringBuilder()
        while (!cursor.atEnd) {
            val c = cursor.peek()
            val next = text.getOrNull(cursor.pos + 1)
            when (c) {
                '\\' if next != null && next in "$`\\\n" -> {
                    if (next != '\n') out.append(next)
                    cursor.pos += 2
                }

                '$' if (next == '\'' || next == '"') -> {
                    out.append(c)
                    cursor.pos++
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
        return out.toString()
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

            next == '"' -> {
                cursor.pos++
                ""
            }

            cursor.skip("$((") -> {
                expansion('(', ')', levels = 2)
            }

            cursor.skip("$(") -> {
                nested()
            }

            cursor.skip($$"${") -> {
                expansion('{', '}')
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

    // ADR-016 the rest of ${...} or $((...)) up to its closing character, as an expansion that only the shell can
    // evaluate. The shell runs the command substitutions in it, as in ${X:-$(cmd)}, so they join the line
    private fun expansion(
        opening: Char,
        closing: Char,
        levels: Int = 1
    ): String {
        var depth = levels
        while (!cursor.atEnd && depth > 0) {
            when (val c = cursor.peek()) {
                '\\' -> {
                    escaped()
                }

                '\'' -> {
                    singleQuoted()
                }

                '"' -> {
                    doubleQuoted()
                }

                '$' -> {
                    dollar()
                }

                '`' -> {
                    backticks()
                }

                else -> {
                    if (c == opening) depth++
                    if (c == closing) depth--
                    cursor.pos++
                }
            }
        }
        return ShellLine.MARK
    }

    // ADR-016 the text of $'...' with its simple escapes decoded. An escape that encodes a character by its number or
    // as a control character, such as \x2e, \056, \u002e, or \cA, becomes an expansion, so that it cannot hide a path
    // from the guard. Any other escape stays as it is
    private fun ansiC(): String {
        cursor.pos++
        val out = StringBuilder()
        while (!cursor.atEnd && cursor.peek() != '\'') {
            if (cursor.peek() == '\\' && cursor.pos + 1 < text.length) {
                val letter = text[cursor.pos + 1]
                out.append(ESCAPES[letter] ?: if (letter in ENCODED) ShellLine.MARK else "\\$letter")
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
        private const val ENCODED = "xuUc01234567"
    }
}
