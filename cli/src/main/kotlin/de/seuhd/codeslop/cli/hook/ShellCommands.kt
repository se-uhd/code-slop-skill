package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.ScriptFiles.Run
import de.seuhd.codeslop.cli.hook.ShellFiles.Script
import de.seuhd.codeslop.cli.hook.ShellLine.Companion.ASSIGNMENT
import de.seuhd.codeslop.cli.lang.ShellHeads
import de.seuhd.codeslop.cli.lang.ShellOptions
import de.seuhd.codeslop.cli.lang.ShellWrappers
import de.seuhd.codeslop.cli.lang.ShellWrappers.Kind
import java.nio.file.Path
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit

internal class ShellCommands private constructor(
    private val files: ShellFiles,
    private val shellLevel: Int,
    private val budget: Budget,
    private val startsOnlyCli: (String) -> Boolean,
    private val start: Path? = files.start
) {
    /**
     * The simple commands of a line, and the constructs in it that the parser cannot follow ([unfollowed]), such as a
     * function definition. A command with only assignments has no words, and [ShellLine.Command.environment] holds the
     * assignments. [skipped] lists the parts that the reader left out although they can run commands, such as the
     * string of `env -S`.
     */
    data class Result(
        val commands: List<ShellLine.Command>,
        val unfollowed: List<String>,
        val skipped: List<String> = emptyList()
    ) {
        /** The constructs that the parser cannot follow and the parts that the reader skipped. */
        val unchecked: List<String> get() = (unfollowed + skipped).distinct()
    }

    /** The limit of the work for one line: the reader parses at most [text] characters of nested text. */
    data class Limits(
        val text: Int = MAX_TEXT
    )

    /**
     * The end of the work for one line, [seconds] after its start and below the hook timeouts of the clients, with the
     * time in nanoseconds from [clock].
     */
    class Deadline(
        val seconds: Long = MAX_SECONDS,
        private val clock: () -> Long = System::nanoTime
    ) {
        private val end = clock() + TimeUnit.SECONDS.toNanos(seconds)

        /** Whether the time for the line has run out. */
        val passed: Boolean get() = clock() > end
    }

    // ADR-016 the readers of a line and of its nested lines share one budget. It holds a count of commands and of
    // nested wrappers, the deadline, and the length of the nested text that they parsed. It also keeps the result of
    // each text, which they parse once for each directory and shell level
    private class Budget(
        private val limits: Limits,
        private val deadline: Deadline
    ) {
        private val results = HashMap<Triple<String, Path?, Int>, Result>()
        private var text = 0L
        private var runs = 0
        var nesting = 0
        val skipped = mutableListOf<String>()

        fun skip(part: String) {
            if (part !in skipped) skipped += part
        }

        // ADR-016 the reason to stop reading a command, or null to read it. Only the nested content counts toward
        // MAX_RUNS, since the length of the line bounds the commands of the line itself
        fun stop(counting: Boolean): String? =
            when {
                counting && ++runs > MAX_RUNS -> RUNS
                nesting >= MAX_NESTING -> "the line nests more than $MAX_NESTING commands"
                else -> late()
            }

        // ADR-016 the result of the text line that the reader parses from the directory start at the shell level, or
        // null when the text is over the budget. A text that it parsed before costs no time, but its commands count
        // toward MAX_RUNS
        fun parse(
            line: String,
            start: Path?,
            level: Int,
            parse: () -> Result
        ): Result? {
            val key = Triple(line, start, level)
            val known = results[key]
            val reason =
                when {
                    known != null -> RUNS.takeIf { counted(known.commands.size) > MAX_RUNS }
                    text + line.length > limits.text -> long()
                    else -> late()
                }
            reason?.let(::skip)
            if (reason == null && known == null) text += line.length
            return if (reason != null) null else known ?: parse().also { results[key] = it }
        }

        private fun counted(commands: Int): Int {
            runs += commands
            return runs
        }

        private fun long(): String = "the nested text of the line has more than ${limits.text} characters"

        private fun late(): String? =
            "reading the line took more than ${deadline.seconds} seconds".takeIf { deadline.passed }
    }

    private val commands = mutableListOf<ShellLine.Command>()
    private val unfollowed = mutableListOf<String>()
    private val reached = IdentityHashMap<ShellLine.Command, MutableSet<Pair<List<String>, List<String>>>>()

    // ADR-016 the commands of the line itself are bounded by its length, so only nested content counts toward MAX_RUNS
    private var counting = shellLevel > 0

    private fun resolve(line: String): Result {
        ShellLine(line, files, start).commands().forEach { command ->
            val words = command.words
            // ADR-016 a reserved word before a subshell, as in then (cd build && make), defines no function
            val function = words.singleOrNull()?.takeIf { NAME.matches(it) && it !in ShellHeads.RESERVED }
            if (command.operator == "(" && function != null) {
                unfollowed += "the line defines the function $function"
            } else {
                run(command, words, emptyList())
            }
        }
        return Result(commands, unfollowed, budget.skipped.toList())
    }

    // ADR-016 each word of a command can start another command, so the reader visits each pair of words and environment
    // once. It stops after MAX_RUNS commands, which xargs and eval can reach with their words, at MAX_NESTING nested
    // wrappers, and at the deadline of the budget
    private fun run(
        command: ShellLine.Command,
        assigned: List<String>,
        environment: List<String>
    ) {
        if (!reached.getOrPut(command, ::mutableSetOf).add(assigned to environment)) return
        val stop = budget.stop(counting)
        if (stop != null) {
            budget.skip(stop)
        } else {
            budget.nesting++
            dispatch(command, assigned, environment)
            budget.nesting--
        }
    }

    private fun dispatch(
        command: ShellLine.Command,
        assigned: List<String>,
        environment: List<String>
    ) {
        val words = assigned.dropWhile(ASSIGNMENT::matches)
        val env = environment + assigned.take(assigned.size - words.size)
        val name = words.firstOrNull()?.substringAfterLast('/')
        val wrapper = name?.let(ShellWrappers::of)
        when {
            name == null -> if (bare(command, env)) commands += command.copy(words = emptyList(), environment = env)
            wrapper != null -> unwrap(command, wrapper, words.drop(1), env)
            else -> named(command, name, words, env)
        }
    }

    private fun named(
        command: ShellLine.Command,
        name: String,
        words: List<String>,
        env: List<String>
    ) {
        val rest = words.drop(1)
        when (name) {
            in ShellHeads.RESERVED -> {
                run(command, rest, env)
            }

            in DEFINITIONS, in HEADERS -> {
                defined(name, rest)?.let { unfollowed += it }
                // ADR-016 for and select assign their variable
                val variable = rest.firstOrNull()?.takeIf { name in HEADERS && NAME.matches(it) }
                if (variable != null) commands += command.copy(words = emptyList(), environment = env + loop(rest))
            }

            "xargs" -> {
                val saved = counting
                counting = true
                Xargs(rest).commands(command).forEach { run(command.copy(words = it, stdin = null), it, env) }
                counting = saved
            }

            in SHELLS -> {
                shell(command, name, rest, env)
            }

            "eval" -> {
                nested(rest.joinToString(" "), "the string of eval", command, env, command.subshells)
            }

            "trap" -> {
                trapAction(rest)?.let { nested(it, "the action of trap", command, env, command.subshells) }
            }

            in SOURCES -> {
                recordCommand(command, words, env)
                runFile(ShellOptions.sourced(rest), command, env, command.subshells, Run.SHELL)
            }

            else -> {
                recordCommand(command, words, env)
            }
        }
    }

    // ADR-016 parses a file that the command from runs as a script, in the way run, so that the guard checks the
    // commands in it. A script that it cannot read, such as one over the size limit, goes to unfollowed. A path from an
    // expansion that runs by itself does not, since the name of the command already does. The reader does not parse a
    // script that only starts the CLI, such as the runner, and returns true for it, so that the caller records the run
    // as a call of the CLI. For a path with an expansion, the reader reports a script with a path from an expansion,
    // and not a file of that name
    private fun runFile(
        file: String?,
        from: ShellLine.Command,
        environment: List<String>,
        subshells: Int,
        run: Run
    ): Boolean {
        if (file == null) return false
        val found = files.script(file, from, run)
        val expanded = ShellLine.MARK in file
        val starter = found is Script.Text && startsOnlyCli(found.text)
        val script = if (expanded) EXPANDED_SCRIPT else "the script $file"
        if (found is Script.Text && !starter) {
            nested(found.text, "the script ${ShellLine.shown(file)}", from, environment, subshells)
        }
        if (found == Script.MISSING && (run == Run.SHELL || !expanded)) {
            unfollowed += "the line runs $script, which code-slop cannot read"
        }
        return starter
    }

    // ADR-016 a command behind env -C runs in a directory that the parser does not follow
    private fun unwrap(
        command: ShellLine.Command,
        wrapper: ShellWrappers.Wrapper,
        words: List<String>,
        environment: List<String>
    ) {
        val reading = wrapper.options(words) { unknown(wrapper, it) }
        val env = environment.toMutableList()
        for ((index, option) in reading.options) {
            if (option.kind == Kind.STRING) budget.skip("the line runs the string of ${wrapper.name} ${option.name}")
            if (option.kind == Kind.DIRECTORY) {
                unfollowed += "the line runs a command in the directory of ${wrapper.name} ${option.name}"
            }
            if (option.environment) {
                val value = wrapper.value(words, index, option).takeIf { option.kind == Kind.VALUE }
                env += value?.let { "${option.name} $it" } ?: words.drop(index).take(option.words).joinToString(" ")
            }
        }
        val last = reading.options.lastOrNull()?.value
        if (last?.kind in STOPS) return
        val rest = words.drop(reading.end)
        val named = rest.dropWhile(ASSIGNMENT::matches)
        val moved = reading.options.any { it.value.kind == Kind.DIRECTORY }
        val inner = if (moved) command.copy(directory = null) else command
        run(inner, named.drop(wrapper.operands), env + rest.take(rest.size - named.size))
    }

    // ADR-016 an option that the wrapper table lacks can take the next word as its value. A wrapper also accepts a
    // prefix of any of its long options. The guard therefore gives the line to the user, but still reads past the
    // option to find each command that can run
    private fun unknown(
        wrapper: ShellWrappers.Wrapper,
        word: String
    ): ShellWrappers.Option? {
        if (word == "-") return null
        val name = word.substringBefore('=')
        unfollowed += "the line has the option $name of ${wrapper.name}, which is not in the wrapper table of code-slop"
        return ShellWrappers.Option(word, 1, Kind.FLAG)
    }

    private fun shell(
        command: ShellLine.Command,
        name: String,
        words: List<String>,
        environment: List<String>
    ) {
        val reading = ShellOptions.read(words)
        // ADR-016 with -n, as in bash -n x.sh, the shell runs nothing. With -s, it reads the standard input, and the
        // words after the options are its arguments
        if (!reading.runs) return
        val operand = words.getOrNull(reading.operand)?.takeUnless { reading.input && !reading.string }
        when {
            reading.string -> {
                operand?.let { nested(it, "the string of $name -c", command, environment, command.subshells + 1) }
            }

            operand != null -> {
                if (runFile(operand, command, environment, command.subshells + 1, Run.SHELL)) {
                    recordCommand(command, words.drop(reading.operand), environment, callsCli = true)
                }
            }

            command.stdin != null -> {
                nested(command.stdin, "the standard input of $name", command, environment, command.subshells + 1)
            }

            else -> {
                unfollowed += "the line runs the standard input of $name, which code-slop cannot read"
            }
        }
    }

    // ADR-016 the commands of a nested line run in the environment and the directory of the command that runs it
    private fun nested(
        line: String,
        description: String,
        from: ShellLine.Command,
        environment: List<String>,
        subshells: Int
    ) {
        val deep = shellLevel >= MAX_SHELL_LEVEL
        val unknown = !deep && ShellLine.unknown(line)
        if (deep) budget.skip("the line nests more than $MAX_SHELL_LEVEL shells")
        if (unknown) unfollowed += "$description comes from an expansion"
        val result = (if (deep || unknown) null else parsed(line, from)) ?: return
        commands +=
            result.commands.map {
                it.copy(
                    environment = environment + it.environment,
                    subshells = subshells + it.subshells
                )
            }
        unfollowed += result.unfollowed
    }

    // ADR-016 each text is parsed once for each directory and shell level, within the budget of the line
    private fun parsed(
        line: String,
        from: ShellLine.Command
    ): Result? =
        budget.parse(line, from.place(), shellLevel) {
            ShellCommands(files, shellLevel + 1, budget, startsOnlyCli, from.place()).resolve(line)
        }

    // ADR-016 records a command and reads its words. callsCli is true when the caller has recognized the command as a
    // run of a script that only starts the CLI, and a run of such a script by its path counts as one too. A command
    // outside the table of the parser and outside FileReaders can take a word of COMMAND_STARTS as an option value,
    // as in script -q git git push. Each such word may therefore start a command. The word push is a push only as the
    // subcommand of git, so make push runs without a question. An assignment before the command can hold a git push
    // that the command runs. The CLI reads its operands as data, except the value of --tests, which the shell sampler
    // runs as a line, as mutation-run.sh runs its fourth operand. A call of the CLI is one that CliCalls recognizes,
    // or a run of a script that only starts the CLI
    private fun recordCommand(
        command: ShellLine.Command,
        words: List<String>,
        environment: List<String>,
        callsCli: Boolean = false
    ) {
        val name = words.first().substringAfterLast('/')
        commands += command.copy(words = words, environment = environment)
        if (ShellLine.MARK in name) unfollowed += "the name of a command comes from an expansion"
        val starter =
            words.first().takeIf { '/' in it }?.let {
                runFile(it, command, environment, command.subshells + 1, Run.PATH)
            } == true
        if (name in TOOLS || FileReaders.reads(name, words.drop(1))) return
        words.drop(1).forEachIndexed { index, word ->
            if (word.substringAfterLast('/') in COMMAND_STARTS) run(command, words.drop(index + 1), environment)
        }
        environment.firstOrNull(GIT_PUSH::containsMatchIn)?.let { unfollowed += "$name can run $it" }
        val tests = if (callsCli || starter || CliCalls.runs(name, words)) tests(words) else emptyList()
        val values = tests + listOfNotNull(words.getOrNull(TEST_OPERAND).takeIf { name == SAMPLER })
        values.forEach { nested(it, "a line that $name runs", command, environment, command.subshells + 1) }
    }

    companion object {
        // ADR-016 the action of trap, which the shell runs as eval does, or null for a reset or a listing
        private fun trapAction(words: List<String>): String? {
            val options = words.dropWhile { it in TRAP_OPTIONS }
            val operands = if (options.firstOrNull() == "--") options.drop(1) else options
            return operands.firstOrNull()?.takeIf { operands.size >= 2 && it != "-" }
        }

        private val TRAP_OPTIONS = setOf("-p", "-l", "-P")

        // ADR-016 the assignments of the variable of for or select, which the guard reads as any other: one for each
        // word after in, or one with an expansion for the positional parameters without in
        private fun loop(rest: List<String>): List<String> {
            val values = if (rest.getOrNull(1) == "in") rest.drop(2).ifEmpty { listOf("") } else listOf(ShellLine.MARK)
            return values.map { "${rest.first()}=$it" }
        }

        // ADR-016 a command without a name still changes the environment or writes to its redirection targets
        private fun bare(
            command: ShellLine.Command,
            environment: List<String>
        ): Boolean = environment.isNotEmpty() || command.targets.isNotEmpty()

        private fun defined(
            name: String,
            rest: List<String>
        ): String? =
            when (name) {
                in HEADERS -> null
                "function" -> "the line defines the function ${rest.firstOrNull().orEmpty()}"
                "case" -> "the line has a case statement"
                else -> "the line defines an alias".takeIf { rest.any { '=' in it } }
            }

        /**
         * Parses [line] into simple commands without reserved words and wrappers, also in `bash -c` and `eval`, within
         * [limits] and [deadline]. [files] supplies the files that the line runs (docs/design.md, posts), and the
         * reader takes a run of a script for which [startsOnlyCli] holds, one that only starts the CLI, for a CLI call.
         */
        fun of(
            line: String,
            files: ShellFiles,
            limits: Limits = Limits(),
            startsOnlyCli: (String) -> Boolean = { false },
            deadline: Deadline = Deadline()
        ): Result = ShellCommands(files, 0, Budget(limits, deadline), startsOnlyCli).resolve(line)

        /** The commands that can post a text. `Posts` reads their arguments. */
        val TOOLS = setOf("gh", "glab", "git", "curl")

        private const val EXPANDED_SCRIPT = "a script with a path from an expansion"
        private const val MAX_SHELL_LEVEL = 8
        private const val MAX_RUNS = 10_000
        private const val RUNS = "the line has more than $MAX_RUNS commands"
        private const val MAX_NESTING = 200

        // ADR-016 far below the timeout of 120 seconds in codex-hooks.json and the pi extension, and below the default
        // timeout of Claude Code, which the template keeps. The rest of the time is for the start of the JVM and the
        // later checks
        private const val MAX_SECONDS = 20L

        // ADR-016 16 scripts at the size limit of ScriptFiles.MAX_FILE, which the parser reads in about a second
        private const val MAX_TEXT = 16 shl 20
        private val STOPS = setOf(Kind.STRING, Kind.QUERY)

        /**
         * Matches a text that runs a Git push by its words: git before push, send-pack, or http-push, also with global
         * options such as -C <dir>, or the program git-push, git-send-pack, or git-http-push.
         */
        val GIT_PUSH =
            Regex(
                """(?<![\w.-])git(?:-|(?:\s+(?:-[Cc]\s+\S+|--(?:git-dir|work-tree|namespace|config-env)\s+\S+|""" +
                    """-\S+))*\s+)(?:push|send-pack|http-push)(?![\w.-])"""
            )
        private val NAME = Regex("""[A-Za-z_][A-Za-z0-9_.:-]*""")
        private val HEADERS = setOf("for", "select")
        private val SHELLS = ShellOptions.SHELLS
        private val SOURCES = setOf("source", ".")
        private val DEFINITIONS = setOf("function", "case", "alias")

        /**
         * The builtins that declare variables and assign each a value that a later command can read as a word, such as
         * `export DIR=build`. The checks that also read `let` or `unset` add them to this set.
         */
        val DECLARATIONS = setOf("export", "declare", "typeset", "local", "readonly")

        // ADR-016 mutation-run.sh passes its fourth operand, the test command, to --tests of the CLI
        private const val SAMPLER = "mutation-run.sh"
        private const val TEST_OPERAND = 4
        private const val TESTS = "--tests"

        // ADR-016 the values of --tests of the CLI, also of a prefix of the option, after = or in the next word
        private fun tests(words: List<String>): List<String> =
            words.indices.drop(1).mapNotNull { index ->
                val word = words[index]
                val name = word.substringBefore('=')
                val option = word.startsWith("--") && name.length > 2 && TESTS.startsWith(name)
                word.substringAfter('=', "").ifEmpty { words.getOrNull(index + 1) }.takeIf { option }
            }

        // ADR-016 git-push, git-send-pack, and git-http-push are the programs of git push, send-pack, and http-push
        private val COMMAND_STARTS =
            buildSet {
                addAll(TOOLS)
                addAll(SHELLS)
                addAll(ShellWrappers.ALL.keys)
                addAll(setOf("xargs", "eval", "git-push", "git-send-pack", "git-http-push"))
            }
    }
}

private fun flag(word: String): Boolean = word.startsWith("-") && word != "-"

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
     * Returns the command lines that `xargs` runs for [command], with the words from its standard input or from the
     * `-a` file. A word that only the shell can resolve stands for the words that the parser cannot read.
     */
    fun commands(command: ShellLine.Command): List<List<String>> {
        val file = argFile
        val input =
            (
                if (file !=
                    null
                ) {
                    command.files.read(file, command.place())
                } else {
                    command.stdin
                }
            )?.takeUnless(ShellLine::unknown)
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
