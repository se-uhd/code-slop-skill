package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.ShellLine.Companion.ASSIGNMENT

internal class ShellCommands private constructor(
    private val files: ShellFiles,
    private val depth: Int
) {
    /**
     * The simple commands of a line, and what the parser cannot follow in it, such as a function. A command with only
     * assignments has no words and its assignments in [ShellLine.Command.environment].
     */
    data class Result(
        val commands: List<ShellLine.Command>,
        val unresolved: List<String>
    )

    private val commands = mutableListOf<ShellLine.Command>()
    private val unresolved = mutableListOf<String>()

    private fun resolve(line: String): Result {
        ShellLine(line, files).commands().forEach { command ->
            val words = command.words
            if (command.operator == "(" && words.size == 1 && NAME.matches(words[0])) {
                unresolved += "the line defines the function ${words[0]}"
            } else {
                run(command, words, emptyList())
            }
        }
        return Result(commands, unresolved)
    }

    private fun run(
        command: ShellLine.Command,
        assigned: List<String>,
        environment: List<String>
    ) {
        val words = assigned.dropWhile(ASSIGNMENT::matches)
        val env = environment + assigned.take(assigned.size - words.size)
        val name = words.firstOrNull()?.substringAfterLast('/') ?: return assigned(command, env)
        val rest = words.drop(1)
        when (name) {
            in RESERVED -> run(command, rest, env)
            in HEADERS -> Unit
            in DEFINITIONS -> defines(name, rest)
            in WRAPPERS -> unwrap(command, WRAPPERS.getValue(name), rest, env)
            "xargs" -> Xargs(rest).commands(command).forEach { run(command.copy(words = it, stdin = null), it, env) }
            in SHELLS -> shell(command, name, rest, env)
            "eval" -> nested(rest.joinToString(" "), "the string of eval", env, command.depth)
            in SOURCES -> found(command, words, env).also { script(rest.firstOrNull(), env, command.depth) }
            else -> found(command, words, env)
        }
    }

    // ADR-016 a script file that the line runs in a shell, which the guard of a push reads as the launcher does
    private fun script(
        file: String?,
        environment: List<String>,
        subshells: Int
    ) {
        val text = file?.let { files.read(it) }
        when {
            file == null -> Unit
            text == null -> unresolved += "the line runs the script $file, which code-slop cannot read"
            else -> nested(text, "the script $file", environment, subshells)
        }
    }

    private fun defines(
        name: String,
        rest: List<String>
    ) {
        when (name) {
            "function" -> unresolved += "the line defines the function ${rest.firstOrNull().orEmpty()}"
            "case" -> unresolved += "the line has a case statement"
            else -> if (rest.any { '=' in it }) unresolved += "the line defines an alias"
        }
    }

    private fun assigned(
        command: ShellLine.Command,
        environment: List<String>
    ) {
        if (environment.isNotEmpty()) commands += command.copy(words = emptyList(), environment = environment)
    }

    private fun unwrap(
        command: ShellLine.Command,
        wrapper: Wrapper,
        words: List<String>,
        environment: List<String>
    ) {
        var index = 0
        var stop = false
        val env = environment.toMutableList()
        while (!stop && index < words.size) {
            val word = words[index]
            if (!flag(word) && !clears(wrapper, word)) break
            stop = word == "--" || stops(wrapper, word)
            if (word.substringBefore('=') in wrapper.strings) {
                unresolved += "the line runs the string of ${wrapper.name} ${word.substringBefore('=')}"
            }
            if (word.substringBefore('=') in wrapper.environment || clears(wrapper, word)) {
                env +=
                    listOfNotNull(word, words.getOrNull(index + 1).takeIf { word in wrapper.valued })
                        .joinToString(" ")
            }
            index += if (word in wrapper.valued) 2 else 1
        }
        val queried = stop && words[index - 1] != "--"
        if (!queried) {
            val rest = words.drop(index)
            val named = rest.dropWhile(ASSIGNMENT::matches)
            run(command, named.drop(wrapper.operands), env + rest.take(rest.size - named.size))
        }
    }

    private fun clears(
        wrapper: Wrapper,
        word: String
    ): Boolean =
        wrapper.letters.isNotEmpty() &&
            (
                word == "-" ||
                    (word.startsWith("-") && !word.startsWith("--") && word.drop(1).any { it in wrapper.letters })
            )

    private fun stops(
        wrapper: Wrapper,
        word: String
    ): Boolean =
        word.substringBefore('=') in wrapper.strings ||
            (!word.startsWith("--") && word.drop(1).any { it in wrapper.queries })

    private fun shell(
        command: ShellLine.Command,
        name: String,
        words: List<String>,
        environment: List<String>
    ) {
        var index = 0
        var string = false
        var input = false
        while (index < words.size && shellOption(words[index])) {
            if (words[index].matches(STRING_OPTION)) string = true
            if (words[index].matches(INPUT_OPTION)) input = true
            index += if (words[index].matches(VALUED_OPTION)) 2 else 1
        }
        if (words.getOrNull(index) in OPTION_ENDS) index++
        // ADR-016 with -s, the shell reads the standard input, and the words after the options are its arguments
        val operand = words.getOrNull(index)?.takeUnless { input && !string }
        when {
            string -> {
                operand?.let { nested(it, "the string of $name -c", environment, command.depth + 1) }
            }

            operand != null -> {
                script(operand, environment, command.depth + 1)
            }

            command.stdin != null -> {
                nested(
                    command.stdin,
                    "the standard input of $name",
                    environment,
                    command.depth + 1
                )
            }

            else -> {
                unresolved += "the line runs the standard input of $name, which code-slop cannot read"
            }
        }
    }

    private fun nested(
        line: String,
        what: String,
        environment: List<String>,
        subshells: Int
    ) {
        if (depth >= MAX_DEPTH) {
            unresolved += "the line nests more than $MAX_DEPTH shells"
        } else if (ShellLine.unknown(line)) {
            unresolved += "$what comes from an expansion"
        } else {
            val result = ShellCommands(files, depth + 1).resolve(line)
            commands +=
                result.commands.map {
                    it.copy(
                        environment = environment + it.environment,
                        depth = subshells + it.depth
                    )
                }
            unresolved += result.unresolved
        }
    }

    private fun found(
        command: ShellLine.Command,
        words: List<String>,
        environment: List<String>
    ) {
        val name = words.first().substringAfterLast('/')
        commands += command.copy(words = words, environment = environment)
        if (ShellLine.MARK in name) unresolved += "the name of a command comes from an expansion"
        val path = words.first().takeIf { '/' in it && !it.startsWith("/") }
        path?.let { files.read(it) }?.takeIf { SHELL_SCRIPT.containsMatchIn(it.lineSequence().first()) }?.let {
            nested(it, "the script $path", environment, command.depth + 1)
        }
        if (name !in TOOLS && name !in PRINTERS) {
            val index = words.indexOfFirst { it.substringAfterLast('/') in ENTRIES }
            if (index > 0) run(command, words.drop(index), environment)
        }
    }

    private data class Wrapper(
        val name: String,
        val valued: Set<String> = emptySet(),
        val operands: Int = 0,
        val queries: String = "",
        val strings: Set<String> = emptySet(),
        val environment: Set<String> = emptySet(),
        val letters: String = ""
    )

    companion object {
        /**
         * The simple commands of [line] without reserved words and wrappers, with those of the strings of `bash -c` and
         * `eval`, whose files come from [read] unless the line writes them (docs/design.md, posts).
         */
        fun of(
            line: String,
            read: (String) -> String?
        ): Result = ShellCommands(ShellFiles(read), 0).resolve(line)

        /** The commands that post a text, whose arguments `Posts` reads. */
        val TOOLS = setOf("gh", "glab", "git", "curl")

        private const val MAX_DEPTH = 8
        private val NAME = Regex("""[A-Za-z_][A-Za-z0-9_.:-]*""")
        private val STRING_OPTION = Regex("""-[^-]*c.*""")
        private val RESERVED =
            setOf("!", "{", "}", "then", "else", "elif", "do", "done", "fi", "esac", "if", "while", "until")
        private val HEADERS = setOf("for", "select")
        private val SHELLS = setOf("bash", "sh", "zsh", "dash", "ksh")
        private val SOURCES = setOf("source", ".")
        private val DEFINITIONS = setOf("function", "case", "alias")
        private val SHELL_SCRIPT = Regex("""^#!\S*[/\s](bash|sh|zsh|dash|ksh)\b""")
        private val VALUED_OPTION = Regex("""[-+][^-]*[oO].*|--rcfile|--init-file""")
        private val INPUT_OPTION = Regex("""-[^-]*s.*""")
        private val OPTION_ENDS = setOf("--", "-")
        private val PRINTERS = setOf("echo", "printf", "print", "which", "type", "whereis", "man", "help", "grep", "rg")
        private val WRAPPERS =
            listOf(
                Wrapper("time", valued = setOf("-o", "-f")),
                Wrapper("builtin"),
                Wrapper("nohup"),
                Wrapper("coproc"),
                Wrapper("noglob"),
                Wrapper("command", queries = "vV"),
                Wrapper("exec", valued = setOf("-a"), letters = "c"),
                Wrapper("nice", valued = setOf("-n", "--adjustment")),
                Wrapper("stdbuf", valued = setOf("-i", "-o", "-e", "--input", "--output", "--error")),
                Wrapper("timeout", valued = setOf("-s", "-k", "--signal", "--kill-after"), operands = 1),
                Wrapper(
                    "env",
                    valued = setOf("-u", "--unset", "-C", "--chdir"),
                    strings = setOf("-S", "--split-string"),
                    environment = setOf("-u", "--unset", "-i", "--ignore-environment"),
                    letters = "i"
                )
            ).associateBy { it.name }
        private val ENTRIES =
            buildSet {
                addAll(TOOLS)
                addAll(SHELLS)
                addAll(WRAPPERS.keys)
                addAll(setOf("xargs", "eval"))
            }
    }
}

private fun flag(word: String): Boolean = word.startsWith("-") && word != "-"

private fun shellOption(word: String): Boolean = word.length > 1 && word[0] in "-+" && word != "--"

internal class Xargs(
    words: List<String>
) {
    private var delimiter: String? = null
    private var replace: String? = null
    private var maxArgs: Int? = null
    private var maxLines: Int? = null
    private var argFile: String? = null
    private val command: List<String> = words.drop(readOptions(words)).ifEmpty { listOf("echo") }

    private fun readOptions(words: List<String>): Int {
        var index = 0
        while (index < words.size && flag(words[index]) && words[index] != "--") {
            index += option(words[index], words.getOrNull(index + 1))
        }
        return if (words.getOrNull(index) == "--") index + 1 else index
    }

    private fun option(
        word: String,
        next: String?
    ): Int {
        val long = word.startsWith("--")
        val key = if (long) word.substringBefore('=') else word.take(2)
        val attached = (if (long) word.substringAfter('=', "") else word.drop(2)).ifEmpty { null }
        val takesNext = attached == null && key in VALUED
        set(LONG[key] ?: key, attached, attached ?: next.takeIf { takesNext })
        return if (takesNext) 2 else 1
    }

    private fun set(
        key: String,
        attached: String?,
        value: String?
    ) {
        when (key) {
            "-0" -> delimiter = "\u0000"
            "-d" -> delimiter = value?.let { ESCAPES[it] ?: it }
            "-I" -> replace = value ?: "{}"
            "-i" -> replace = attached ?: "{}"
            "-n" -> maxArgs = value?.toIntOrNull()
            "-L" -> maxLines = value?.toIntOrNull()
            "-l" -> maxLines = attached?.toIntOrNull() ?: 1
            "-a" -> argFile = value
        }
    }

    /**
     * The command lines that `xargs` runs in [command] with the words of its standard input or of the file of `-a`. A
     * word that only the shell can resolve stands for the words that the parser cannot read.
     */
    fun commands(command: ShellLine.Command): List<List<String>> {
        val file = argFile
        val input = (if (file != null) command.files.read(file) else command.stdin)?.takeUnless(ShellLine::unknown)
        val replacement = replace
        return when {
            replacement != null -> lines(input).map { item -> this.command.map { it.replace(replacement, item) } }
            input == null -> listOf(this.command + ShellLine.MARK)
            else -> groups(input).map { this.command + it }
        }
    }

    private fun lines(input: String?): List<String> =
        input?.lines()?.filter { it.isNotEmpty() } ?: listOf(ShellLine.MARK)

    private fun groups(input: String): List<List<String>> {
        val lines = maxLines
        val groups =
            if (lines != null) {
                input
                    .lines()
                    .filter { it.isNotBlank() }
                    .chunked(lines.coerceAtLeast(1))
                    .map { it.flatMap(::split) }
            } else {
                val items = delimiter?.let { input.split(it).dropLastWhile(String::isEmpty) } ?: split(input)
                items.chunked((maxArgs ?: items.size).coerceAtLeast(1))
            }
        return groups.ifEmpty { listOf(emptyList()) }
    }

    private fun split(text: String): List<String> {
        val words = mutableListOf<String>()
        var word: StringBuilder? = null
        TOKEN.findAll(text).forEach { match ->
            val (single, double, escaped) = match.destructured
            val blank = match.groupValues[BLANK]
            val plain = match.groupValues[PLAIN]
            if (blank.isNotEmpty()) {
                word?.let { words += it.toString() }
                word = null
            } else {
                val part = word ?: StringBuilder().also { word = it }
                part
                    .append(single)
                    .append(double.replace(QUOTED_ESCAPE, "$1"))
                    .append(escaped)
                    .append(plain)
            }
        }
        word?.let { words += it.toString() }
        return words
    }

    private companion object {
        private val VALUED =
            setOf("-d", "--delimiter", "-I", "-n", "--max-args", "-L", "--max-lines", "-a", "--arg-file") +
                setOf("-E", "--eof", "-P", "--max-procs", "-s", "--max-chars")
        private val LONG =
            mapOf(
                "--null" to "-0",
                "--delimiter" to "-d",
                "--replace" to "-I",
                "--max-args" to "-n",
                "--max-lines" to "-L",
                "--arg-file" to "-a"
            )
        private val ESCAPES = mapOf("\\n" to "\n", "\\t" to "\t", "\\0" to "\u0000")
        private val TOKEN = Regex("""'([^']*)'|"((?:[^"\\]|\\.)*)"|\\(.)|(\s+)|([^\s'"\\]+)""")
        private val QUOTED_ESCAPE = Regex("""\\(.)""")
        private const val BLANK = 4
        private const val PLAIN = 5
    }
}
