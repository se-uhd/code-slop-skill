package de.seuhd.codeslop.cli.lang

/**
 * Splits a shell file into simple commands and keeps the quotes in their words. It first blanks comments, heredoc
 * bodies, and programs in other languages, so that a line of an awk program is not a command. A word that holds such a
 * program keeps its text, such as a `jq` filter, and command substitutions in a heredoc body stay as words of its line.
 * A line splits at `;`, `&&`, `||`, `|`, and `&`, except inside quotes, `(( ))`, `$( )`, `${ }`, and a `[[ ]]` at the
 * start of a command. In a `case` statement, it also splits at `;;`, `;&`, and `;;&` and at each clause pattern, such
 * as `a | b)`, which belongs to no command.
 */
class ShellCommands(
    file: SourceFile
) {
    /**
     * A simple command and the [operator] after it, which is null at the end of a line and before a `case` pattern. A
     * `(` that opens a subshell is a word of its own, and the `)` that closes it is not a word. The last command in the
     * subshell takes the operator after the `)`, also when the `)` is on a later line, unless its own operator is `&`.
     */
    data class Command(
        val words: List<String>,
        val operator: String?,
        /** The offset of the first word in the file. */
        val offset: Int,
        /** The offset after the last word in the file. */
        val end: Int,
        /** The offsets in the file of the characters of each of the [words]. */
        val spans: List<IntRange> = emptyList(),
        /**
         * Whether the command is part of an `if`, `elif`, `while`, or `until` condition, which ends at its `then` or
         * `do`, also on a later line ([ShellHeads.condition]).
         */
        val condition: Boolean = false,
        /** The number of subshells around the command, such as 2 for `x` in `( (x) )`. */
        val subshells: Int = 0
    ) {
        /** The number of [words] before the [name], as [ShellHeads.length] counts them. */
        val head: Int by lazy { ShellHeads.length(words) }

        private val command: List<String> by lazy { words.drop(head) }

        /**
         * The command name after the words that [ShellHeads] reads, such as `grep` in `then ! X=1 grep` or `load` in
         * `setup () { load helper; }`.
         */
        val name: String get() = command.firstOrNull().orEmpty()

        /**
         * The words of the command that the wrappers run ([ShellHeads.unwrapped]), such as `grep -q x` in
         * `env LC_ALL=C grep -q x`, or none after a query such as `command -v`.
         */
        val running: List<String> by lazy { ShellHeads.unwrapped(command) }

        /** Whether a `!` before the [name] negates the exit status, as in `then ! grep -q x log`. */
        val negated: Boolean get() = "!" in words.take(head)

        val text: String get() = words.joinToString(" ")

        val arguments: List<String> get() = command.drop(1)

        /** The [arguments] without the redirections and their targets, such as `x` in `cat > out x`. */
        val operands: List<String> get() = arguments.let { all -> operands(all).map(all::get) }

        /** The offset of the [name] in the file. */
        val nameOffset: Int get() = spans.getOrNull(head)?.first ?: offset

        /** The offsets in the file of the characters of each of the [arguments]. */
        val argumentSpans: List<IntRange> get() = spans.drop(head + 1)
    }

    /** The text of each line, with comments, heredoc bodies, `case` patterns, and embedded programs blanked. */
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

    /**
     * The commands in [logical] that start on [line], counted from 1. A line inside a multiline quote or substitution
     * has none, and a multiline command belongs to the line where it starts.
     */
    fun commands(line: Int): List<Command> = byLine[line - 1]

    /** The command in [logical] that spans [offset], also on a later line of the command, or null. */
    fun at(offset: Int): Command? = logical.lastOrNull { it.offset <= offset }?.takeIf { offset < it.end }

    private val openUpTo = HashMap<Int, Int>()

    private val byLine: List<List<Command>> by lazy {
        val found = List(lines.size) { mutableListOf<Command>() }
        for (command in logical) {
            val at = starts.binarySearch(command.offset)
            found[if (at >= 0) at else -at - 2] += command
        }
        found
    }

    /**
     * The commands of the file outside command substitutions. A backslash at the end of a line joins the next line, as
     * in the shell. A quote, a substitution, or an array such as `arr=(` continues a command over lines unless it never
     * closes. Only the `)` that matches the `(` of a subshell closes the subshell.
     */
    val logical: List<Command> by lazy { commandsIn(0, text.length) }

    /** The commands in [logical], each followed by the commands in its command substitutions up to 200 levels deep. */
    val all: List<Command> by lazy { buildList { logical.forEach { nested(it, this) } } }

    /**
     * A command substitution, `$(...)` or backquotes, that opens at [offset], with its [commands], which end at a line
     * feed as in [logical].
     */
    data class Substitution(
        val offset: Int,
        val commands: List<Command>
    )

    /** The outermost command substitutions that start in [range], outside single quotes and escapes. */
    fun substitutions(range: IntRange): List<Substitution> {
        val found = mutableListOf<Substitution>()
        var quote: Char? = null
        var index = range.first
        while (index < range.last) {
            val c = text[index]
            val substitution = if (expands(quote)) substitution(text, index, openUpTo) else null
            when {
                substitution != null -> {
                    val close = minOf(substitution.last, range.last + 1)
                    found += Substitution(index, commandsIn(substitution.first, close))
                    index = close
                }

                quote != '\'' && c == '\\' -> {
                    index++
                }

                quote != null -> {
                    if (c == closer(quote)) quote = null
                }

                else -> {
                    quote = opened(text, index)?.also { if (it == DOLLAR_QUOTE) index++ }
                }
            }
            index++
        }
        return found
    }

    private fun nested(
        command: Command,
        found: MutableList<Command>
    ) {
        val work = ArrayDeque(listOf(command to 0))
        while (work.isNotEmpty()) {
            val (next, depth) = work.removeFirst()
            found += next
            if (depth >= MAX_DEPTH) continue
            substitutions(next.offset until next.end).forEach { substitution ->
                substitution.commands.forEach { work.addLast(it to depth + 1) }
            }
        }
    }

    private fun commandsIn(
        from: Int,
        until: Int
    ): List<Command> {
        val carry = Carry()
        val lines = LogicalLines(until)
        val found = mutableListOf<Command>()
        var range = lines.from(from)
        while (range != null) {
            val commands = split(text.substring(range), range.first, carry)
            carry.applyPending(found.lastOrNull())?.let { found[found.lastIndex] = it }
            found += commands
            range = lines.from(range.last + 2)
        }
        return found
    }

    private inner class LogicalLines(
        private val until: Int
    ) {
        private var openArray = false

        fun from(start: Int): IntRange? {
            if (start >= until) return null
            var range = start until lineEnd(start, until)
            var from = start
            while (range.last + 1 < until) {
                from = arrayEnd(from..range.last) ?: break
                range = start until lineEnd(from, until)
            }
            return range
        }

        private fun arrayEnd(range: IntRange): Int? {
            if (openArray) return null
            val line = text.substring(range)
            val open =
                Splitter(line, range.first, patterns, Carry()).takeIf { "=(" in line }?.also { it.run() }?.openArray
            val end = open?.let { closing(text, it + 1, limit = until, open = openUpTo) }
            if (open != null && end == null) openArray = true
            return end?.plus(1)
        }
    }

    private fun lineEnd(
        start: Int,
        until: Int
    ): Int =
        closing(text, start, '\n', emptyMap(), until, openUpTo)
            ?: text.indexOf('\n', start).takeIf { it in 0 until until }
            ?: until

    private fun split(
        text: String,
        base: Int,
        carry: Carry
    ): List<Command> = Splitter(text, base, patterns, carry).run().map(::withPrograms)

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

    companion object {
        /**
         * [word] without its quotes and escapes, as the shell removes them: a backslash outside quotes escapes the next
         * character, and one in double quotes escapes `$`, a backquote, `"`, `\`, and a line feed.
         */
        fun unquoted(word: String): String {
            val out = StringBuilder()
            var quote: Char? = null
            var index = 0
            while (index < word.length) {
                val c = word[index]
                val next = word.getOrNull(index + 1)
                when {
                    c == quote -> {
                        quote = null
                    }

                    quote == null && (c == '"' || c == '\'') -> {
                        quote = c
                    }

                    c == '\\' && next != null && (quote == null || (quote == '"' && next in ESCAPED)) -> {
                        if (next != '\n') out.append(next)
                        index++
                    }

                    else -> {
                        out.append(c)
                    }
                }
                index++
            }
            return out.toString()
        }

        /**
         * Matches a redirection with its target in the same word, such as `2>err` or `>&2`, or without, such as `>&`.
         * Group 1 holds the target, or is empty when the target is the next word.
         */
        val REDIRECTION = Regex("""^[0-9&]*(?:<<<|<<|<>|<|>>|>\||>)&?(.*)$""", RegexOption.DOT_MATCHES_ALL)

        /**
         * The indexes of [words], from [from] on, that hold neither a [REDIRECTION] nor its target, such as 2 but not 1
         * for `> out x`.
         */
        fun operands(
            words: List<String>,
            from: Int = 0
        ): List<Int> {
            val found = mutableListOf<Int>()
            var index = from
            while (index < words.size) {
                val target = REDIRECTION.matchEntire(words[index])?.groupValues?.get(1)
                if (target == null) found += index
                index += if (target == "") 2 else 1
            }
            return found
        }

        private const val ESCAPED = "$`\"\\\n"
        private const val MAX_DEPTH = 200
    }
}

private val PAREN_LEVELS = mapOf('(' to 1, ')' to -1)

private fun ShellCommands.Command.followedBy(next: String?): ShellCommands.Command =
    if (next == null || operator == "&") this else copy(operator = next)

private class Carry {
    var condition = false
    var subshells = 0
    private var operator: String? = null
    var brackets = 0
        private set

    fun follow(next: String) {
        operator = next
    }

    fun bracket(c: Char) {
        if (c == '(') {
            brackets++
        } else if (c == ')' && brackets > 0) {
            brackets--
        }
    }

    fun applyPending(command: ShellCommands.Command?): ShellCommands.Command? {
        val followed = command?.followedBy(operator)
        operator = null
        return followed
    }
}

private const val DOLLAR_QUOTE = '$'

private fun opened(
    text: String,
    index: Int
): Char? =
    when (val c = text[index]) {
        '\'', '"', '`' -> c
        '$' -> DOLLAR_QUOTE.takeIf { text.getOrNull(index + 1) == '\'' }
        else -> null
    }

private fun closer(quote: Char): Char = if (quote == DOLLAR_QUOTE) '\'' else quote

private fun expands(quote: Char?): Boolean = quote == null || quote == '"'

private fun substitution(
    text: String,
    index: Int,
    open: MutableMap<Int, Int>? = null
): IntRange? =
    when {
        text.startsWith("$(", index) -> {
            val known = open != null && (open[index] ?: -1) >= text.length
            val close = if (known) null else closing(text, index + 2, open = open)
            if (close == null && open != null) open[index] = text.length
            (index + 2)..(close ?: text.length)
        }

        text[index] == '`' -> {
            (index + 1)..backquoted(text, index + 1)
        }

        else -> {
            null
        }
    }

private fun backquoted(
    text: String,
    from: Int
): Int {
    var index = from
    while (index < text.length && text[index] != '`') index += if (text[index] == '\\') 2 else 1
    return minOf(index, text.length)
}

private class Frame(
    private val stop: Char,
    private val levels: Map<Char, Int>,
    /** The offset of the `$(` or `${` that opens the frame, or -1 for the frame where the scan starts. */
    val start: Int = -1
) {
    private var depth = 1
    var quote: Char? = null
        private set

    fun closes(c: Char): Boolean = quote == null && c == stop && depth == 1

    /** The `$(` or `${` that opens a nested frame at [index] of [text], or null. */
    fun opener(
        text: String,
        index: Int
    ): String? = if (expands(quote)) FRAME_OPENERS.at(text, index) else null

    fun read(
        text: String,
        index: Int
    ): Int {
        val c = text[index]
        val quote = quote
        val quoted = if (quote == null) opened(text, index) else null
        when {
            quote != '\'' && c == '\\' -> return index + 1
            quote != null -> if (c == closer(quote)) this.quote = null
            quoted != null -> this.quote = quoted
            else -> depth += levels[c] ?: 0
        }
        return if (quoted == DOLLAR_QUOTE) index + 1 else index
    }
}

private fun closing(
    text: String,
    from: Int,
    stop: Char = ')',
    levels: Map<Char, Int> = PAREN_LEVELS,
    limit: Int = text.length,
    open: MutableMap<Int, Int>? = null
): Int? {
    val frames = ArrayDeque(listOf(Frame(stop, levels)))
    var index = from
    while (index < limit) {
        val frame = frames.last()
        val opener = frame.opener(text, index)
        if (opener != null && stillOpen(open, index, limit)) break
        when {
            opener != null -> {
                val levels = if (opener == SUBSTITUTION) PAREN_LEVELS else emptyMap()
                frames.addLast(Frame(FRAMES.getValue(opener), levels, index))
                index++
            }

            frame.closes(text[index]) -> {
                frames.removeLast()
                if (frames.isEmpty()) return index
            }

            else -> {
                index = frame.read(text, index)
            }
        }
        index++
    }
    return ended(frames, stop, index >= limit, limit, open)
}

private fun ended(
    frames: List<Frame>,
    stop: Char,
    scanned: Boolean,
    limit: Int,
    open: MutableMap<Int, Int>?
): Int? {
    if (!scanned) return null
    open?.let { frames.drop(1).forEach { frame -> it[frame.start] = maxOf(it[frame.start] ?: -1, limit) } }
    return limit.takeIf { stop == '\n' && frames.size == 1 && frames.last().quote == null }
}

private fun stillOpen(
    open: Map<Int, Int>?,
    index: Int,
    limit: Int
): Boolean = open != null && (open[index] ?: -1) >= limit

private const val SUBSTITUTION = "$("
private const val PARAMETER = $$"${"

private val FRAMES = linkedMapOf(SUBSTITUTION to ')', PARAMETER to '}')

private val FRAME_OPENERS = Openers(FRAMES.keys)

private class Openers(
    openers: Collection<String>
) {
    private val byFirst = openers.groupBy { it.first() }

    fun at(
        text: String,
        index: Int
    ): String? = byFirst[text[index]]?.firstOrNull { text.startsWith(it, index) }
}

private fun operatorAt(
    line: String,
    index: Int
): String? =
    when (line[index]) {
        ';' -> {
            when (line.getOrNull(index + 1)) {
                ';' -> if (line.getOrNull(index + 2) == '&') ";;&" else ";;"
                '&' -> ";&"
                else -> ";"
            }
        }

        '&' -> {
            when {
                line.getOrNull(index + 1) == '&' -> "&&"
                redirection(line, index) -> null
                else -> "&"
            }
        }

        '|' -> {
            if (line.getOrNull(index + 1) == '|') "||" else "|"
        }

        else -> {
            null
        }
    }

private fun redirection(
    line: String,
    index: Int
): Boolean = line.getOrNull(index - 1) == '>' || line.getOrNull(index + 1) == '>'

private class Splitter(
    private val line: String,
    private val base: Int,
    private val patterns: Set<Int>,
    private val carry: Carry
) {
    private val commands = mutableListOf<ShellCommands.Command>()
    private val words = mutableListOf<String>()
    private val spans = mutableListOf<IntRange>()
    private val word = StringBuilder()
    private var wordStart = -1
    private var firstOffset = -1
    private var lastEnd = -1
    private var quote: Char? = null
    private var index = 0
    private val opened = ArrayDeque<String>()
    private var expansions = 0
    private var afterSubshell = -1
    private var closesOfCommand = 0
    private var afterClose = false

    private var arrayAt = -1

    val openArray: Int? get() = arrayAt.takeIf { ARRAY in opened }

    fun run(): List<ShellCommands.Command> {
        while (index < line.length) {
            val c = line[index]
            when {
                quote != null -> quoted(c)
                opened.isEmpty() && base + index in patterns -> endCommand(null)
                escaped(c) -> Unit
                opens(c) -> Unit
                subshell(c) -> Unit
                opened.isNotEmpty() -> nested(c)
                c.isWhitespace() -> endWord()
                else -> operatorOrWord(c)
            }
            index++
        }
        endCommand(null)
        return commands
    }

    private fun escaped(c: Char): Boolean {
        when {
            c != '\\' || index + 1 >= line.length -> return false
            line[index + 1] == '\n' -> index++
            else -> append(line.substring(index, index + 2))
        }
        return true
    }

    private fun opens(c: Char): Boolean {
        val quote = opened(line, index)
        val opener = OPENERS.at(line, index)
        when {
            quote != null -> {
                append(if (quote == DOLLAR_QUOTE) "$'" else c.toString()).also { this.quote = quote }
            }

            opener != null && (opener != TEST || opened.isNotEmpty() || commandStart) -> {
                open(opener)
            }

            c == '(' && opened.isEmpty() && ShellHeads.ASSIGNMENT.matches(word) -> {
                open(ARRAY)
                arrayAt = base + index
            }

            else -> {
                return false
            }
        }
        return true
    }

    private val commandStart: Boolean
        get() = word.isEmpty() && (afterSubshell == words.size || ShellHeads.length(words) == words.size)

    private fun subshell(c: Char): Boolean {
        val opens = c == '(' && HEAD_PARENTHESES.matchAt(line, index) == null && commandStart
        val ends = c == ')' && carry.subshells > 0 && carry.brackets == 0
        if (opened.isNotEmpty() || !(opens || ends)) return false
        endWord()
        if (opens) {
            word.append(c)
            wordStart = index
            endWord(index + 1)
            carry.subshells++
            afterSubshell = words.size
        } else {
            carry.subshells = maxOf(0, carry.subshells - 1)
            if (words.isNotEmpty()) closesOfCommand++
            afterClose = true
        }
        return true
    }

    private fun quoted(c: Char) {
        if (quote == '"' && line.startsWith("$(", index)) {
            val end = minOf((closing(line, index + 2) ?: line.length) + 1, line.length)
            word.append(line, index, end)
            index = end - 1
            return
        }
        word.append(c)
        if (c == closer(quote!!)) {
            quote = null
        } else if (c == '\\' && quote != '\'' && index + 1 < line.length) {
            word.append(line[++index])
        }
    }

    private fun nested(c: Char) {
        val closer = CLOSERS.getValue(opened.last())
        when {
            line.startsWith(closer, index) -> append(closer).also { if (opened.removeLast() in WORDS) expansions-- }
            c == '(' && opened.last() != PARAMETER -> open("(")
            c.isWhitespace() && expansions == 0 -> endWord()
            else -> append(c.toString())
        }
    }

    private fun open(opener: String) {
        append(if (opener == ARRAY) "(" else opener)
        opened.addLast(opener)
        if (opener in WORDS) expansions++
    }

    private fun append(text: String) {
        if (word.isEmpty()) wordStart = index
        word.append(text)
        index += text.length - 1
    }

    private fun endWord(end: Int = index) {
        if (word.isNotEmpty()) {
            words += word.toString()
            if (firstOffset < 0) firstOffset = base + wordStart
            lastEnd = base + minOf(end, line.length)
            spans += (base + wordStart) until lastEnd
        }
        word.clear()
    }

    private fun operatorOrWord(c: Char) {
        val operator = operatorAt(line, index)
        if (operator == null) {
            append(c.toString())
            carry.bracket(c)
        } else {
            endCommand(operator)
            index += operator.length - 1
        }
    }

    private fun endCommand(operator: String?) {
        endWord()
        if (words.isNotEmpty()) {
            carry.condition = ShellHeads.condition(words, carry.condition)
            commands +=
                ShellCommands.Command(
                    words.toList(),
                    operator,
                    firstOffset,
                    lastEnd,
                    spans.toList(),
                    carry.condition,
                    carry.subshells + closesOfCommand
                )
        } else if (afterClose && operator != null && commands.isEmpty()) {
            carry.follow(operator)
        } else if (afterClose && operator != null) {
            commands[commands.lastIndex] = commands.last().followedBy(operator)
        }
        words.clear()
        spans.clear()
        closesOfCommand = 0
        afterClose = false
        firstOffset = -1
        afterSubshell = -1
    }

    private companion object {
        private const val TEST = "[["
        private const val ARITHMETIC = "(("
        private val HEAD_PARENTHESES = Regex(ShellHeads.PARENTHESES)
        private const val ARRAY = "=("
        private val WORDS = setOf(SUBSTITUTION, PARAMETER, ARRAY)
        private val OPENERS = Openers(listOf(TEST, ARITHMETIC, SUBSTITUTION, PARAMETER))
        private val CLOSERS =
            mapOf(TEST to "]]", ARITHMETIC to "))", SUBSTITUTION to ")", PARAMETER to "}", "(" to ")", ARRAY to ")")
    }
}
