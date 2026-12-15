package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.ShellHeads
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.Deadlines

private const val PROFILE = "shell/bats"

internal object BatsBodies {
    private val TERMINATORS = setOf(";;", ";&", ";;&")
    private val LISTS = setOf("&&", "||", "|")

    /** The commands of each test and each function in [file], one list of line and command pairs per body. */
    fun of(file: SourceFile): List<List<Pair<Int, ShellCommands.Command>>> {
        val commands = file.shellCommands
        val bodies = BatsTests.tests(file) + BatsTests.functions(file).values
        return bodies.sortedBy { it.lines.firstOrNull() }.map { body ->
            body.lines.flatMap { line -> BatsTests.commands(commands, body, line).map { line to it } }
        }
    }

    /** The index of the last command in [body] that is not a keyword that closes a block, such as `fi`, or -1. */
    fun last(body: List<ShellCommands.Command>): Int = body.indexOfLast { it.name !in ShellHeads.CLOSERS }

    /**
     * Whether the list with the command at [index] in [body] ends the body. Only `&&`, `||`, and `|` then join the
     * command to the [last] command, so that the status of the list is the status of the body.
     */
    fun endsBody(
        body: List<ShellCommands.Command>,
        index: Int,
        last: Int
    ): Boolean = (index until last).all { body[it].operator in LISTS }

    /**
     * Whether [command] ends a clause of a `case` statement that ends its body, so that the body returns its status.
     * [after] holds the commands after it, and only later clauses of this `case` and of enclosing ones may follow.
     */
    fun endsCase(
        command: ShellCommands.Command,
        after: List<ShellCommands.Command>
    ): Boolean {
        val ends = command.operator in TERMINATORS || after.firstOrNull()?.name == "esac"
        var depth = 0
        val close =
            after.indexOfFirst {
                if (it.name == "case") depth++
                it.name == "esac" && depth-- == 0
            }
        val rest = after.drop(close + 1)
        return ends && close >= 0 && (rest.isEmpty() || endsCase(after[close], rest))
    }
}

/**
 * `ignored-check-status`: bats ignores the status of a negated command, such as `! grep -q error log`, unless its list
 * ends the test or the function ([BatsBodies.endsBody]), so the negation never fails the test. The last command of a
 * `case` clause that ends the test or the function counts as last, and `|| false` after the command fails the test.
 */
class BatsIgnoredNegation : Detector {
    override val rule = "ignored-check-status"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        BatsBodies
            .of(file)
            .flatMap { body ->
                val commands = body.map { it.second }
                val last = BatsBodies.last(commands)
                body.filterIndexed { index, _ -> ignored(commands, index, last) }
            }.map { Finding(it.first, MESSAGE) }
            .distinct()

    private fun ignored(
        commands: List<ShellCommands.Command>,
        index: Int,
        last: Int
    ): Boolean {
        val command = commands[index]
        return command.negated && !command.condition && !counted(commands, index, last)
    }

    private fun counted(
        commands: List<ShellCommands.Command>,
        index: Int,
        last: Int
    ): Boolean =
        BatsBodies.endsBody(commands, index, last) ||
            BatsBodies.endsCase(commands[index], commands.subList(index + 1, commands.size)) ||
            failed(commands, index)

    private fun failed(
        commands: List<ShellCommands.Command>,
        index: Int
    ): Boolean {
        val next = commands.getOrNull(index + 1)
        return commands[index].operator == "||" && next?.running == listOf("false") && next.operator != "||"
    }

    private companion object {
        const val MESSAGE =
            "bats ignores the status of a negated command unless it ends the test, so the negation never fails. " +
                "Use run ! with the command, or append || false."
    }
}

/**
 * `ignored-check-status`: `local`, `export`, `readonly`, or `declare` with a command substitution in the value, such as
 * `local out=$(render)`, which returns the status of the declaration and hides the status of the command.
 */
class BatsMaskedStatus : Detector {
    override val rule = "ignored-check-status"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        BatsBodies
            .of(file)
            .flatten()
            .filter { (_, command) -> masks(file, command) }
            .map { Finding(it.first, MESSAGE) }
            .distinct()

    private fun masks(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean {
        val assignment = command.arguments.indexOfFirst(ShellHeads.ASSIGNMENT::matches)
        val start = command.argumentSpans.getOrNull(assignment)?.first
        return command.name in DECLARATIONS &&
            start != null &&
            SUBSTITUTION.containsMatchIn(file.code.substring(start, command.end.coerceAtLeast(start)))
    }

    private companion object {
        private val DECLARATIONS = setOf("local", "export", "readonly", "declare", "typeset")
        private val SUBSTITUTION = Regex("""\$\((?!\()|`""")
        const val MESSAGE =
            "The declaration returns its own status and hides the status of the command substitution, so a failed " +
                "command does not fail the test. Declare the variable first, and assign it on a line of its own."
    }
}

/**
 * `swallowed-failure`: a check followed by `|| true`, `|| :`, or `|| return 0` in a test. A check is a test command,
 * such as `[`, `[[`, `((`, or `test`, an assertion of bats-assert, or `grep -q`.
 */
class BatsSwallowedCheck : Detector {
    override val rule = "swallowed-failure"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = file.shellCommands
        return BatsTests.tests(file).flatMap { test ->
            test.lines
                .filter { line ->
                    BatsTests.pipelines(BatsTests.commands(commands, test, line)).zipWithNext().any { (left, right) ->
                        left.last().operator == "||" && check(left.last()) && swallows(right.first())
                    }
                }.map { Finding(it, MESSAGE) }
        }
    }

    private fun check(command: ShellCommands.Command): Boolean {
        val words = command.running
        val name = words.firstOrNull().orEmpty()
        return name in setOf("[", "test") || name.startsWith("[[") || name.startsWith("((") ||
            name.startsWith("assert") || name.startsWith("refute") ||
            (name == "grep" && words.drop(1).any { quiet(it) })
    }

    private fun quiet(argument: String): Boolean =
        argument == "--quiet" || argument == "--silent" || (SHORT_OPTIONS.matches(argument) && 'q' in argument)

    private fun swallows(command: ShellCommands.Command): Boolean {
        val running = command.running
        val words = running.take(1) + ShellCommands.operands(running, 1).map(running::get)
        return words == listOf("true") || words == listOf(":") || words == listOf("return", "0")
    }

    private companion object {
        private val SHORT_OPTIONS = Regex("""^-[A-Za-z]+$""")
        const val MESSAGE = "The check passes also when it fails, because || ends its list with success. Remove it."
    }
}

/**
 * `broad-expected-failure`: `run ! grep`, and `! grep` as the last command of a test or a function. Both forms also
 * pass when grep fails with status 2 on an error, such as a missing file, while `run -1 grep` passes only on no match.
 */
class BatsNegatedGrep : Detector {
    override val rule = "broad-expected-failure"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        BatsBodies
            .of(file)
            .flatMap { body ->
                val last = BatsBodies.last(body.map { it.second })
                body.filterIndexed { index, (_, command) ->
                    val run = command.name == "run" && command.arguments.take(2) == listOf("!", "grep")
                    run || (index == last && command.negated && command.running.firstOrNull() == "grep")
                }
            }.map { Finding(it.first, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "The negation also passes when grep fails with status 2 on an error, such as a missing file. " +
                "Use run -1 grep, which passes only when no line matches."
    }
}

/**
 * `uncontrolled-clock-or-locale`: a check that reads `SECONDS`, the seconds since the start of the shell, such as
 * `((SECONDS < 10))`, also as the condition of `if` or `while`, so its result depends on how long the run takes. A
 * read that only limits a polling loop does not count ([Deadlines]).
 */
class BatsElapsedSeconds :
    CommandDetector(
        "uncontrolled-clock-or-locale",
        "The check reads SECONDS, the seconds since the shell started, so it fails on a slow machine."
    ) {
    override val severity = Severity.CANDIDATE

    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean {
        val name = command.running.firstOrNull().orEmpty()
        val check = name in setOf("[", "test") || name.startsWith("[[") || name.startsWith("((")
        val read = SECONDS.find(file.text.substring(command.offset, command.end))?.range?.first
        return check && read != null && !Deadlines.limits(file, command.offset + read)
    }

    private companion object {
        private val SECONDS = Regex("""\bSECONDS\b""")
    }
}

/**
 * `proof-by-absent-log-line`: a check that the output of `run` lacks a text that the production code spells out with
 * at least three words, such as `[[ $output != *"the import stopped"* ]]`. A reworded log message passes the check.
 */
class BatsAbsentLogLine : Detector {
    override val rule = "proof-by-absent-log-line"
    override val profile = PROFILE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = file.shellCommands
        val production by lazy { context.phraseIndex(file.language.id, MIN_WORDS) }
        return commands.lines.indices
            .filter { index ->
                commands.commands(index + 1).any { command ->
                    absent(command).any { Phrases.words(it) >= MIN_WORDS && production.spells(it) }
                }
            }.map { Finding(it + 1, MESSAGE) }
    }

    private fun absent(command: ShellCommands.Command): List<String> {
        val words = command.words
        val negation = words.indexOf("!=")
        val output = words.getOrNull(negation - 1)?.let(BatsTests::readsRun) == true
        return if (command.name == "[[" && output) {
            val glob = words.getOrNull(negation + 1).orEmpty()
            QUOTED.findAll(glob).map { Phrases.normalize(it.groupValues[1]) }.toList()
        } else {
            emptyList()
        }
    }

    private companion object {
        const val MIN_WORDS = 3
        private val QUOTED = Regex(""""([^"$]+)"""")
        const val MESSAGE = "The test proves that nothing happened by the absence of a log text. Assert the state."
    }
}
