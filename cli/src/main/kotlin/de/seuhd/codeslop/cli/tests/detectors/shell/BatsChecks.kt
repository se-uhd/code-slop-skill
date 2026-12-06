package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.Deadlines

private const val PROFILE = "shell/bats"

internal object BatsBodies {
    private val CLOSERS = setOf("fi", "done", "esac", "}", ";;")
    private val TERMINATORS = setOf(";;", ";&", ";;&")

    /** The commands of each test and each function of [file], each body as a list of its lines and commands. */
    fun of(file: SourceFile): List<List<Pair<Int, ShellCommands.Command>>> {
        val commands = ShellCommands(file)
        val bodies = BatsTests.tests(file) + BatsTests.functions(file).values
        return bodies.sortedBy { it.lines.firstOrNull() }.map { body ->
            body.lines.flatMap { line -> BatsTests.commands(commands, body, line).map { line to it } }
        }
    }

    /** The index of the last command of [body] that is no keyword that closes a block, such as `fi`, or -1. */
    fun last(body: List<Pair<Int, ShellCommands.Command>>): Int = body.indexOfLast { it.second.name !in CLOSERS }

    /**
     * Whether [command] ends a clause of a `case` statement that ends its body, so that its status is that of the
     * body. Of [after], the commands after it, only the later clauses of the statement and of those around it follow.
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

    /** Whether [command] negates its status with `!`, as in `! grep -q error log`, without `run`. */
    fun negated(command: ShellCommands.Command): Boolean = command.words.firstOrNull() == "!"
}

/**
 * `ignored-check-status`: bats ignores the status of a negated command, such as `! grep -q error log`, unless it is
 * the last command of the test or the function, so the negation never fails it. The last command of a clause of a
 * `case` statement that ends the test or the function counts as its last command.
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
                body.take(BatsBodies.last(body).coerceAtLeast(0)).filterIndexed { index, (_, command) ->
                    BatsBodies.negated(command) && !BatsBodies.endsCase(command, commands.drop(index + 1))
                }
            }.map { Finding(it.first, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "bats ignores the status of a negated command unless it ends the test, so the negation never fails. " +
                "Use run ! with the command, or append || false."
    }
}

/**
 * `ignored-check-status`: `local`, `export`, `readonly`, or `declare` with a command substitution in a value, such as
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
        val assignment = command.arguments.indexOfFirst { ASSIGNMENT.containsMatchIn(it) }
        val start = command.argumentSpans.getOrNull(assignment)?.first
        return command.name in DECLARATIONS &&
            start != null &&
            SUBSTITUTION.containsMatchIn(file.code.substring(start, command.end.coerceAtLeast(start)))
    }

    private companion object {
        private val DECLARATIONS = setOf("local", "export", "readonly", "declare", "typeset")
        private val ASSIGNMENT = Regex("""^[A-Za-z_]\w*=""")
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
        val commands = ShellCommands(file)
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
        val name = command.name
        return name in setOf("[", "test") || name.startsWith("[[") || name.startsWith("((") ||
            name.startsWith("assert") || name.startsWith("refute") ||
            (name == "grep" && command.arguments.any { quiet(it) })
    }

    private fun quiet(argument: String): Boolean =
        argument == "--quiet" || argument == "--silent" || (SHORT_OPTIONS.matches(argument) && 'q' in argument)

    private fun swallows(command: ShellCommands.Command): Boolean =
        command.name == "true" || command.name == ":" || (command.name == "return" && command.arguments == listOf("0"))

    private companion object {
        private val SHORT_OPTIONS = Regex("""^-[A-Za-z]+$""")
        const val MESSAGE = "The check passes also when it fails, because || ends its list with success. Remove it."
    }
}

/**
 * `broad-expected-failure`: `run ! grep`, and `! grep` as the last command of a test or a function. Both pass also
 * when grep fails with the status 2 of an error, such as a missing file, where `run -1 grep` accepts only no match.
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
                val last = BatsBodies.last(body)
                body.filterIndexed { index, (_, command) ->
                    val run = command.name == "run" && command.arguments.take(2) == listOf("!", "grep")
                    run || (index == last && BatsBodies.negated(command) && command.name == "grep")
                }
            }.map { Finding(it.first, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "The negation passes also when grep fails with the status 2 of an error, such as a missing file. " +
                "Use run -1 grep, which passes only when no line matches."
    }
}

/**
 * `uncontrolled-clock-or-locale`: a check that reads `SECONDS`, the seconds since the start of the shell, such as
 * `((SECONDS < 10))`, also as the condition of `if` or `while`, so its result depends on the time of the run. A read
 * that only limits a polling loop passes ([Deadlines]).
 */
class BatsElapsedSeconds :
    CommandDetector(
        "uncontrolled-clock-or-locale",
        "The check reads SECONDS, the time that the test ran, so a slow machine fails it."
    ) {
    override val severity = Severity.CANDIDATE

    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean {
        val name = command.words.firstOrNull { it !in KEYWORDS }.orEmpty()
        val check = name in setOf("[", "test") || name.startsWith("[[") || name.startsWith("((")
        val read = SECONDS.find(file.text.substring(command.offset, command.end))?.range?.first
        return check && read != null && !Deadlines.limits(file, command.offset + read)
    }

    private companion object {
        private val SECONDS = Regex("""\bSECONDS\b""")
        private val KEYWORDS = setOf("if", "elif", "while", "until", "!")
    }
}

/**
 * `proof-by-absent-log-line`: a check that the output of `run` lacks a text that the production code spells out with
 * at least three words, such as `[[ $output != *"the import stopped"* ]]`. A new wording of the log passes it.
 */
class BatsAbsentLogLine : Detector {
    override val rule = "proof-by-absent-log-line"
    override val profile = PROFILE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = ShellCommands(file)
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
