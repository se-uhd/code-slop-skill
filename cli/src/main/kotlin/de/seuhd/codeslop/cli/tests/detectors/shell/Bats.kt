package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SupportDetector
import de.seuhd.codeslop.cli.tests.detectors.common.Deadlines
import de.seuhd.codeslop.cli.util.Glob

private const val PROFILE = "shell/bats"

internal object BatsTests {
    /** The lines of a test or a function, and whether its body follows its header on the same line. */
    data class Test(
        val lines: List<Int>,
        val inline: Boolean = false
    )

    private val function = Regex("""^\s*(?:function\s+([\w:-]+)|([\w:-]+)\s*\(\s*\))\s*\{?\s*$""")
    private val inlineTest = Regex("""^@test\s.*\{.*}$""")
    private val runVariable = Regex("""\$\{?(?:status|output|lines|stderr)\b""")
    private val prints = setOf("echo", "printf", "true", ":", "log")

    fun tests(file: SourceFile): List<Test> = blocks(file).filter { it.first == null }.map { it.second }

    fun functions(file: SourceFile): Map<String, Test> =
        blocks(file).mapNotNull { (name, body) -> name?.let { it to body } }.toMap()

    private fun blocks(file: SourceFile): List<Pair<String?, Test>> {
        val blocks = mutableListOf<Pair<String?, Test>>()
        var open: Block? = null
        file.codeLines.forEachIndexed { index, line ->
            val current = open
            val trimmed = line.trim()
            when {
                current == null && inlineTest.matches(trimmed) -> {
                    blocks += null to Test(listOf(index + 1), inline = true)
                }

                current == null -> {
                    open = header(line)
                }

                trimmed.startsWith("}") && indent(line) <= current.indent -> {
                    blocks += current.name to Test(current.lines)
                    open = null
                }

                else -> {
                    current.add(index + 1, line)
                }
            }
        }
        return blocks
    }

    private fun indent(line: String): Int = line.length - line.trimStart().length

    private fun header(line: String): Block? {
        val trimmed = line.trim()
        val declared = function.matchEntire(line)
        return when {
            trimmed.startsWith("@test") && trimmed.endsWith("{") -> {
                Block(null, indent(line))
            }

            declared != null && !line.first().isWhitespace() -> {
                Block(declared.groupValues[1].ifEmpty { declared.groupValues[2] }, 0)
            }

            else -> {
                null
            }
        }
    }

    /**
     * The commands on [line] of [test]. In a one-line test, such as `@test "x" { run tool; }`, they are the commands
     * between its braces.
     */
    fun commands(
        commands: ShellCommands,
        test: Test,
        line: Int
    ): List<ShellCommands.Command> {
        val all = commands.commands(line)
        val first = all.firstOrNull()
        val open = first?.words?.indexOf("{") ?: -1
        val head =
            first?.takeIf { open >= 0 && open + 1 < it.words.size }?.let {
                it.copy(
                    words = it.words.drop(open + 1),
                    spans = it.spans.drop(open + 1),
                    offset =
                        it.spans.getOrNull(open + 1)?.first ?: it.offset
                )
            }
        return if (test.inline) (listOfNotNull(head) + all.drop(1)).filter { it.words != listOf("}") } else all
    }

    private class Block(
        val name: String?,
        val indent: Int
    ) {
        val lines = mutableListOf<Int>()
        private var skipDepth = 0

        private var awaitsBrace = false

        fun add(
            number: Int,
            line: String
        ) {
            val trimmed = line.trim()
            when {
                awaitsBrace -> {
                    skipDepth += braces(line).also { awaitsBrace = false }
                }

                skipDepth > 0 -> {
                    skipDepth += braces(line)
                }

                function.matches(line) -> {
                    skipDepth = braces(line)
                    awaitsBrace = skipDepth == 0
                }

                trimmed.isNotEmpty() && trimmed != "{" -> {
                    lines += number
                }
            }
        }
    }

    private fun braces(line: String): Int = line.count { it == '{' } - line.count { it == '}' }

    /** Whether [command] runs a check, such as `[` or `grep`, also behind a wrapper (`Command.running`). */
    fun check(command: ShellCommands.Command): Boolean {
        val name = command.running.firstOrNull() ?: command.name
        return name in
            setOf(
                "[",
                "[[",
                "test",
                "grep",
                "diff",
                "cmp"
            ) || name.startsWith("((") || name.startsWith("[[") ||
            name.startsWith("assert") || name.startsWith("refute")
    }

    /** Whether [text] reads a variable that `run` sets, such as `$output` or `${lines[0]}`. */
    fun readsRun(text: String): Boolean = runVariable.containsMatchIn(text)

    fun printsOnly(commands: List<ShellCommands.Command>): Boolean =
        commands.size == 1 && commands.single().name in prints

    fun pipelines(commands: List<ShellCommands.Command>): List<List<ShellCommands.Command>> {
        val pipelines = mutableListOf<MutableList<ShellCommands.Command>>(mutableListOf())
        for (command in commands) {
            pipelines.last() += command
            if (command.operator != "|") pipelines += mutableListOf<ShellCommands.Command>()
        }
        return pipelines.filter { it.isNotEmpty() }
    }
}

/**
 * `ignored-check-status`: bats ignores the status of a check in an `&&` list unless the list ends the test or the
 * function ([BatsBodies.endsBody]). Bash before 4.1 does not end a test on a failed `[[ ]]` or `(( ))` unless
 * `|| false` follows it or it is last in the body or in a `case` clause that ends the body. The Bash version of a file
 * comes from the first glob of `[tests.bats.bash-files]` that matches it, or else from `[tests.bats] bash`. A file that
 * tests load, such as `tests/helper.bash`, gets the oldest Bash of those tests.
 */
class BatsCheckBeforeAnd : Detector {
    override val rule = "ignored-check-status"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val test = context.testFiles.isTest(file.path)
        val loaders = if (test) emptyList() else context.functions.loaders(file.path, file.language)
        val oldBash = (listOf(file) + loaders).any { bash(context.config, it.path)?.let(::beforeFourOne) == true }
        return BatsBodies
            .of(file)
            .flatMap { body ->
                val commands = body.map { it.second }
                val last = BatsBodies.last(commands)
                body.indices.groupBy { body[it].first }.mapNotNull { (line, indices) ->
                    when {
                        indices.any { ignored(commands, it, last) } -> Finding(line, AND)
                        oldBash && conditional(commands, indices, last) -> Finding(line, OLD_BASH)
                        else -> null
                    }
                }
            }.distinct()
    }

    private fun ignored(
        commands: List<ShellCommands.Command>,
        index: Int,
        last: Int
    ): Boolean {
        val command = commands[index]
        val right = commands.getOrNull(index + 1) ?: return false
        val start = (index downTo 1).firstOrNull { commands[it - 1].operator != "|" } ?: 0
        val reads = (start..index).any { BatsTests.readsRun(commands[it].text) }
        return command.operator == "&&" && BatsTests.check(command) && (reads || BatsTests.check(right)) &&
            !command.condition && !BatsBodies.endsBody(commands, index, last)
    }

    private fun bash(
        config: Config,
        path: String
    ): String? =
        config
            .table(BASH_FILES)
            .values.entries
            .firstOrNull { Glob(it.key).matches(path) }
            ?.value as? String
            ?: config.string(BASH)

    private fun beforeFourOne(version: String): Boolean {
        val (major, minor) = (version.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)).take(2)
        return major < FOUR || (major == FOUR && minor < 1)
    }

    private fun conditional(
        commands: List<ShellCommands.Command>,
        indices: List<Int>,
        last: Int
    ): Boolean {
        val command = commands[indices.first()]
        val first = command.name
        val conditional = !command.condition && (first.startsWith("[[") || first.startsWith("(("))
        val end = indices.firstOrNull { commands[it].operator != "|" } ?: indices.last()
        val ends =
            BatsBodies.endsBody(commands, end, last) ||
                BatsBodies.endsCase(commands[end], commands.subList(end + 1, commands.size))
        return conditional && indices.none { commands[it].operator == "||" } && !ends
    }

    private companion object {
        const val AND =
            "bats ignores the status of a check before && unless it ends the test, so this check never fails. " +
                "Split it into its own line."
        const val OLD_BASH =
            "Bash before 4.1 ignores a failed [[ ]] or (( )) unless it ends the test. Append || false, or use [ ]."
        const val FOUR = 4
        const val BASH = "tests.bats.bash"
        const val BASH_FILES = "tests.bats.bash-files"
    }
}

/**
 * `always-passing-test`: a `run` with a status and output that the test never reads. Printing them does not count as
 * reading, but a call of a test helper that reads them does, also of a helper in a file that the test loads, such as
 * `output_has` from `load helper` ([de.seuhd.codeslop.cli.tests.TestFunctions]).
 */
class BatsUnreadRun : Detector {
    override val rule = "always-passing-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = file.shellCommands
        val readers =
            context.functions.checking(file) { source, function ->
                (source.lineOf(function.body.first)..source.lineOf(function.body.last)).any {
                    reads(source.shellCommands.commands(it), emptySet())
                }
            }
        return BatsTests.tests(file).flatMap { test -> unread(commands, test, readers) }
    }

    private fun unread(
        commands: ShellCommands,
        test: BatsTests.Test,
        readers: Set<String>
    ): List<Finding> {
        val findings = mutableListOf<Finding>()
        var open: Int? = null
        val after = mutableListOf<ShellCommands.Command>()

        fun close() {
            open?.takeIf { !reads(after, readers) }?.let { findings += Finding(it, MESSAGE) }
        }
        for (line in test.lines) {
            for (command in BatsTests.commands(commands, test, line)) {
                if (runs(command)) {
                    close()
                    open = line
                    after.clear()
                } else {
                    after += command
                }
            }
        }
        close()
        return findings.distinct()
    }

    private fun runs(command: ShellCommands.Command): Boolean {
        val argument = command.arguments.firstOrNull().orEmpty()
        return command.name == "run" && argument != "!" && !Regex("""^-\d""").matches(argument)
    }

    private fun reads(
        commands: List<ShellCommands.Command>,
        readers: Set<String>
    ): Boolean =
        commands.any { it.name.startsWith("assert") || it.name.startsWith("refute") || it.name in readers } ||
            BatsTests.pipelines(commands).any { pipeline ->
                pipeline.any { BatsTests.readsRun(it.text) } && !BatsTests.printsOnly(pipeline)
            }

    private companion object {
        const val MESSAGE = "The test never reads the status or the output of run, so the command cannot fail the test."
    }
}

/**
 * A detector that reports each command of a bats file that [matches] accepts at the line where the command starts, also
 * a command of a substitution over lines.
 */
abstract class CommandDetector(
    final override val rule: String,
    private val message: String
) : Detector {
    final override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = file.shellCommands
        return (if (substituted) commands.all else commands.logical)
            .asSequence()
            .filter { matches(file, it) }
            .map { file.lineOf(it.offset) }
            .distinct()
            .sorted()
            .map { Finding(it, message) }
            .toList()
    }

    /** Whether [matches] also receives the commands inside command substitutions, at any depth. */
    protected open val substituted: Boolean = false

    protected abstract fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean
}

/** `skip-without-reason`: `skip` without a reason, also with an empty one. */
class BatsSkipWithoutReason : CommandDetector("skip-without-reason", "A skip without a reason. Pass the reason.") {
    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean = command.name == "skip" && command.arguments.all { it.trim('"', '\'').isBlank() }
}

internal object Sleeps {
    /**
     * Whether [command] runs `sleep` with a duration: directly, by its path, or through a wrapper such as `flock`
     * ([ShellCommands.Command.running]).
     */
    fun sleeps(command: ShellCommands.Command): Boolean =
        command.running.firstOrNull()?.substringAfterLast('/') == "sleep" && command.running.size > 1

    /**
     * Whether [command] runs in the background: it ends with `&`, or it is in a subshell or a brace group that ends
     * with `&`, such as `( sleep 1; unlock ) &`.
     */
    fun background(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean {
        val tokens = file.tokens
        val first = tokens.indexAt(command.offset)
        val groups = sequenceOf(first).filter { tokens.partner(it) > it } + tokens.enclosings(first)
        return command.operator == "&" ||
            groups.any { open ->
                val close = tokens.partner(open)
                tokens[open].text in setOf("(", "{") && tokens.isSymbol(close + 1, "&") &&
                    !tokens.isSymbol(close + 2, ">")
            }
    }
}

/**
 * `fixed-sleep`: `sleep` with any duration, also by its path, through a wrapper, or in a substitution at any depth,
 * outside a loop that polls for a condition and not in the background.
 */
class BatsSleep :
    CommandDetector(
        "fixed-sleep",
        "A fixed sleep makes the test slow and flaky. Wait for the condition in a loop with a deadline."
    ) {
    override val substituted = true

    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean = Sleeps.sleeps(command) && !Sleeps.background(file, command) && !file.loops.polling(command.offset)
}

/**
 * `fixed-sleep` as a candidate: a sleep in the background, such as `( sleep 1; unlock ) &`, which acts on the code
 * under test after a delay while the test waits for it. Whether the code sees the event in time depends on the delay.
 */
class BatsDelayedAction :
    CommandDetector(
        "fixed-sleep",
        "A command runs in the background after a fixed delay, so the outcome depends on the time. Trigger the " +
            "event when the code waits for it."
    ) {
    override val severity = Severity.CANDIDATE

    override val substituted = true

    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean = Sleeps.sleeps(command) && Sleeps.background(file, command) && !file.loops.polling(command.offset)
}

/**
 * `always-passing-test`: a check that compares a value with itself, such as `[ "$output" = "$output" ]` or
 * `assert_equal "$status" "$status"`, and holds whatever the command did.
 */
class BatsSelfComparison :
    CommandDetector(
        "always-passing-test",
        "The check compares a value with itself, so it never fails. Compare with the expected value."
    ) {
    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean {
        val negated = command.negated
        val name = command.running.firstOrNull()
        val arguments = command.running.drop(1)
        val operands =
            when (name) {
                "[" -> arguments.takeIf { it.lastOrNull() == "]" }?.dropLast(1)?.takeIf { it.size == 3 }
                "test" -> arguments.takeIf { it.size == 3 }
                "[[" -> arguments.takeIf { it.lastOrNull() == "]]" }?.dropLast(1)?.takeIf { it.size == 3 && exact(it) }
                else -> null
            }
        val compared =
            if (name == "assert_equal" && arguments.size == 2) {
                arguments
            } else {
                operands?.takeIf { it[1] in HOLDING }?.let { listOf(it[0], it[2]) }
            }
        return !negated && compared != null && normalize(compared[0]) == normalize(compared[1])
    }

    private fun exact(operands: List<String>): Boolean =
        operands[1] in setOf("-eq", "-le", "-ge") || operands[2].firstOrNull() in setOf('"', '\'')

    private fun normalize(word: String): String =
        word
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .replace(Regex("""\$\{(\w+)}""")) { "$" + it.groupValues[1] }

    private companion object {
        private val HOLDING = setOf("=", "==", "-eq", "-le", "-ge")
    }
}

/** `retry-hides-flaky-test`: `BATS_TEST_RETRIES` runs a failed test again, so a flaky test passes. */
class BatsRetry :
    PatternDetector(
        "retry-hides-flaky-test",
        PROFILE,
        """\bBATS_TEST_RETRIES=["']?[1-9]""",
        "A retry hides a flaky test. Remove BATS_TEST_RETRIES, and fix the cause of the flakiness."
    )

/**
 * `focused-test`: the tag `bats:focus` in a comment `# bats test_tags=` or `# bats file_tags=` runs the tagged tests
 * alone.
 */
class BatsFocusedTest : Detector {
    override val rule = "focused-test"
    override val profile = PROFILE

    private val tag = Regex("""^\s*#\s*bats\s+(?:test|file)_tags=.*\bbats:focus\b""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        file.lines.withIndex().filter { tag.containsMatchIn(it.value) }.map {
            Finding(it.index + 1, "The tag bats:focus turns off every other test. Remove it.")
        }
}

/**
 * `uncontrolled-clock-or-locale`: a call of `date` that reads the clock or depends on the time zone, as the first
 * command of a command substitution at any depth, also behind a wrapper. A read that only limits a polling loop does
 * not count, as for [de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector].
 */
class BatsClock : Detector {
    override val rule = "uncontrolled-clock-or-locale"
    override val profile = PROFILE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = file.shellCommands
        return commands.all
            .flatMap { commands.substitutions(it.offset until it.end) }
            .filter { substitution ->
                val date = substitution.commands.firstOrNull()?.let(Dates::called)
                date != null && Dates.uncontrolled(date) && !Deadlines.limits(file, substitution.offset)
            }.map { Finding(file.lineOf(it.commands.first().offset), MESSAGE) }
            .distinct()
    }

    private companion object {
        const val MESSAGE = "The test reads the wall clock or depends on the time zone."
    }
}

internal object DollarSigns {
    /** Whether the shell expands the `$` at [offset] in [file]: in code or in double quotes, but not in a comment. */
    fun expanded(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val string = file.strings.firstOrNull { offset in it.range }
        val template = string?.let { content -> file.parts.firstOrNull { it.content == content }?.template }
        val quote = string?.let { file.text.getOrNull((template ?: it).start - 1) }
        return file.code.getOrNull(offset) == '$' || quote == '"'
    }
}

/**
 * `double-reads-arguments-by-position`: a stub that reads an argument by its position from the end, such as
 * `${@: -2:1}`, in code or in a double-quoted string. The detector also scans support files, such as a stub script
 * without an extension that a test puts on the path.
 */
class BatsPositionalArguments : SupportDetector {
    override val rule = "double-reads-arguments-by-position"
    override val profile = PROFILE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        POSITION
            .findAll(file.text)
            .filter { DollarSigns.expanded(file, it.range.first) }
            .map { Finding(file.lineOf(it.range.first), MESSAGE) }
            .distinct()
            .toList()

    private companion object {
        private val POSITION = Regex("""\$\{[@*]:\s*-\d""")
        const val MESSAGE = "A stub reads arguments by position, so reordering the flags fails the test."
    }
}
