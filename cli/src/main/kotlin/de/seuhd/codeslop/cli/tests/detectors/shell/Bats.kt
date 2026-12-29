package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellBody
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.shell.ShellStatement
import de.seuhd.codeslop.cli.lang.shell.ShellWord
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SkipDetector
import de.seuhd.codeslop.cli.tests.SupportDetector
import de.seuhd.codeslop.cli.tests.detectors.common.Deadlines
import de.seuhd.codeslop.cli.util.Glob

private const val PROFILE = "shell/bats"

internal object BatsTests {
    private val RUN = setOf("status", "output", "lines", "stderr")
    private val PRINTS = setOf("echo", "printf", "true", ":", "log")
    private val CHECKS = setOf("[", "[[", "((", "test", "grep", "diff", "cmp")
    private val SUCCEEDS = setOf("true", ":", "echo", "printf")

    /** Whether [command] runs a check: a test command, `grep`, `diff`, `cmp`, or an assertion of bats-assert. */
    fun check(command: ShellCommand): Boolean =
        command.name in CHECKS || command.name.startsWith("assert") || command.name.startsWith("refute")

    /** Whether [command] reads a variable that `run` sets, such as `$output`, `${#lines[@]}`, or `status` in `((`. */
    fun readsRun(command: ShellCommand): Boolean = command.parameters.any { it.name in RUN }

    /** Whether [command] reads a variable that `run` sets in its [word]. */
    fun readsRun(
        command: ShellCommand,
        word: ShellWord
    ): Boolean = command.parameters.any { it.name in RUN && it.offset in word.range }

    /** Whether a command of [statement] in [file], also in a command substitution, reads a variable that `run` sets. */
    fun readsRun(
        file: SourceFile,
        statement: ShellStatement
    ): Boolean = file.shellTree.commands(statement.start, statement.end).any(::readsRun)

    /**
     * Whether [command] in [file] reads the result of `run`: an assertion of bats-assert, a call of a function in
     * [readers], or a read of a variable that `run` sets, unless the command only prints it, as `echo "$output"` does
     * when no pipe takes the output.
     */
    fun readsRun(
        file: SourceFile,
        command: ShellCommand,
        readers: Set<String>
    ): Boolean {
        val prints = command.name in PRINTS && !command.statement.piped
        return command.name.startsWith("assert") || command.name.startsWith("refute") || command.name in readers ||
            (!prints && readsRun(file, command.statement))
    }

    /** Whether [statement] succeeds whatever came before, such as `true`, `:`, `echo`, or `return 0`. */
    fun succeeds(statement: ShellStatement): Boolean {
        val command = statement.command ?: return false
        return command.name in SUCCEEDS || (command.name == "return" && command.arguments.singleOrNull()?.value == "0")
    }

    /** The commands of [body] in [file], without those of a function that it declares. */
    fun commands(
        file: SourceFile,
        body: ShellBody
    ): List<ShellCommand> = file.shellTree.commands(body.declaration)

    /** The statements of [body] in [file], without those of a function that it declares. */
    fun statements(
        file: SourceFile,
        body: ShellBody
    ): List<ShellStatement> = file.shellTree.statements(body.declaration)

    /** The statements in the tests and the functions of [file] that do not give the status of their body. */
    fun inner(file: SourceFile): List<ShellStatement> =
        file.shellTree.bodies
            .flatMap { statements(file, it) }
            .filter { !it.last && !it.condition && it.substitution == null }
}

internal object BatsBash {
    private const val BASH = "tests.bats.bash"
    private const val BASH_FILES = "tests.bats.bash-files"
    private const val MESSAGE =
        "holds a [[ ]] or (( )) in the middle of a test. Bash before 4.1 ignores its failure, and the scan reports " +
            "it only when [tests.bats] bash names such a version. Set it to the oldest Bash that runs the tests."

    /** The version in the configuration that runs the file at [path], or null when no setting names one. */
    fun version(
        config: Config,
        path: String
    ): String? =
        config
            .table(BASH_FILES)
            .values.entries
            .firstOrNull { Glob(it.key).matches(path) }
            ?.value as? String
            ?: config.string(BASH)

    /** Whether [statement] is a `[[ ]]` or `(( ))` on its own, whose failure Bash before 4.1 ignores. */
    fun conditional(statement: ShellStatement): Boolean =
        statement.command?.name in setOf("[[", "((") && statement.parent == null && !statement.negated

    /** The row of the first [conditional] in one of [files] for which the configuration names no version, or null. */
    fun missing(
        files: Sequence<SourceFile>,
        context: ScanContext
    ): String? =
        files
            .filter { context.applies(PROFILE, it) && version(context.config, it.path) == null }
            .firstNotNullOfOrNull { file -> BatsTests.inner(file).firstOrNull(::conditional)?.let { file to it } }
            ?.let { [file, found] -> row("missing-bash-version", MESSAGE, file.path, file.lineOf(found.start)) }
}

/**
 * `neverfail-test`: errexit ignores a failed command before `&&`, so a check on the left of `&&` never fails a test
 * unless its list gives the status of the body, as the last statement of a test or a function does. A check counts
 * when it reads the result of `run` or when another check follows the `&&`. Bash before 4.1 also ignores a failed
 * `[[ ]]` or `(( ))` that does not give the status of the body. The Bash version of a file comes from the first glob of
 * `[tests.bats.bash-files]` that matches it, or else from `[tests.bats] bash`. A file that tests load, such as
 * `tests/helper.bash`, gets the oldest Bash of those tests.
 */
class BatsCheckBeforeAnd : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val test = context.testFiles.isTest(file.path)
        val loaders = if (test) emptyList() else context.functions.loaders(file.path, file.language)
        val versions = (listOf(file) + loaders).mapNotNull { BatsBash.version(context.config, it.path) }
        val oldBash = versions.any(::beforeFourOne)
        return BatsTests
            .inner(file)
            .flatMap { statement -> issues(file, statement, oldBash) }
            .distinct()
            .sortedBy { it.line }
    }

    override fun notes(
        files: Sequence<SourceFile>,
        context: ScanContext
    ): List<String> = listOfNotNull(BatsBash.missing(files, context))

    private fun issues(
        file: SourceFile,
        statement: ShellStatement,
        oldBash: Boolean
    ): List<DetectorIssue> {
        val ignored = oldBash && BatsBash.conditional(statement)
        val old = listOfNotNull(DetectorIssue(file.lineOf(statement.start), OLD_BASH).takeIf { ignored })
        if (statement.parent != null || statement.operator == null) return old
        return old +
            ands(statement).flatMap { and ->
                val left = and.left ?: return@flatMap emptyList()
                val right = and.right?.first?.command
                val counted = BatsTests.readsRun(file, left) || right?.let(BatsTests::check) == true
                left.exposed
                    .filter { counted && lost(statement, it) }
                    .mapNotNull { it.command }
                    .filter { BatsTests.check(it) && !it.statement.negated }
                    .map { DetectorIssue(file.lineOf(it.start), AND) }
            }
    }

    private fun ands(statement: ShellStatement): List<ShellStatement> =
        if (statement.operator == null) {
            emptyList()
        } else {
            listOfNotNull(statement.takeIf { it.operator == ShellStatement.AND }) +
                listOfNotNull(statement.left, statement.right).flatMap(::ands)
        }

    private fun lost(
        list: ShellStatement,
        command: ShellStatement
    ): Boolean = command in list.exposed && command !== list.final

    private fun beforeFourOne(version: String): Boolean {
        val [major, minor] = (version.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)).take(2)
        return major < FOUR || (major == FOUR && minor < 1)
    }

    private companion object {
        const val AND =
            "This check never fails, because bats ignores the status of a check before && unless its list ends the " +
                "test. Split the check into its own line."
        const val OLD_BASH =
            "Bash before 4.1 ignores a failed [[ ]] or (( )) unless it ends the test. Append || false, or use [ ]."

        // External: https://bats-core.readthedocs.io/en/stable/gotchas.html Bash 4.1 changed the set -e handling of
        // [[ ]] and (( ))
        const val FOUR = 4
    }
}

/**
 * `neverfail-test`: a `run` whose status and output the test never reads before the next `run` or its end. Printing
 * them does not count as reading, but a call of a test helper that reads them does, also of a helper in a file that the
 * test loads, such as `output_has` from `load helper` ([de.seuhd.codeslop.cli.tests.TestFunctions]). `run !` and
 * `run -N` check the status themselves, also after other options of `run`.
 */
class BatsUnreadRun : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val readers =
            context.functions.checking(file) { source, function ->
                source.shellTree
                    .commands(function.body.first, function.body.last + 1)
                    .filter { !it.statement.background }
                    .any { BatsTests.readsRun(source, it, emptySet()) }
            }
        return file.shellTree.tests.flatMap { test -> unread(file, test, readers) }
    }

    private fun unread(
        file: SourceFile,
        test: ShellBody,
        readers: Set<String>
    ): List<DetectorIssue> {
        val issues = mutableListOf<DetectorIssue>()
        var open: ShellCommand? = null
        for (command in BatsTests.commands(file, test).filter { it.statement.substitution == null }) {
            if (runs(command)) {
                open?.let { issues += DetectorIssue(file.lineOf(it.start), MESSAGE) }
                open = command
            } else if (BatsTests.readsRun(file, command, readers)) {
                open = null
            }
        }
        open?.let { issues += DetectorIssue(file.lineOf(it.start), MESSAGE) }
        return issues.distinct()
    }

    private fun runs(command: ShellCommand): Boolean {
        val options = command.arguments.map { it.value.orEmpty() }.takeWhile { it == "!" || it.startsWith("-") }
        return command.name == "run" && options.none { it == "!" || STATUS.matches(it) }
    }

    private companion object {
        private val STATUS = Regex("""-\d+""")
        const val MESSAGE = "The test never reads the status or the output of run. The command cannot fail the test."
    }
}

/**
 * A detector that reports each command of a bats file that [matches] accepts at the line where the command starts,
 * with [substituted] also a command inside a command substitution.
 */
abstract class CommandDetector(
    final override val rule: String,
    private val message: String
) : Detector {
    final override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        file.shellTree.commands
            .asSequence()
            .filter { substituted || it.statement.substitution == null }
            .filter { matches(file, it) }
            .map { file.lineOf(it.start) }
            .distinct()
            .sorted()
            .map { DetectorIssue(it, message) }
            .toList()

    /** Whether [matches] also receives the commands inside command substitutions, at any depth. */
    protected open val substituted: Boolean = false

    protected abstract fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean
}

/** `neverfail-test`: `skip` without a reason, also with an empty one. */
class BatsSkipWithoutReason :
    CommandDetector("neverfail-test", "A skip without a reason. Pass the reason."),
    SkipDetector {
    override fun reasoned(file: SourceFile): List<Int> =
        file.shellTree.commands
            .filter { it.name == SKIP && !blank(it) }
            .map { it.start }

    override fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean = command.name == SKIP && blank(command)

    private fun blank(command: ShellCommand): Boolean = command.arguments.all { it.value?.isBlank() == true }

    private companion object {
        const val SKIP = "skip"
    }
}

/**
 * `fixed-wait`: `sleep` with any duration, also by its path or in a command substitution, outside a loop that polls
 * for a condition and not in the background. A wrapper before `sleep`, such as `timeout`, hides it.
 */
class BatsSleep :
    CommandDetector(
        "fixed-wait",
        "A fixed sleep makes the test slow and flaky. Wait for the condition in a loop with a deadline."
    ) {
    override val substituted = true
    override val standIn get() = true

    override fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean =
        command.runs("sleep") && command.arguments.isNotEmpty() && !command.statement.background &&
            !file.loops.polling(command.start)
}

/**
 * `fixed-wait` as a warning: a sleep in the background, such as `( sleep 1; unlock ) &`, which acts on the system
 * under test after a delay while the test waits for it. Whether the code receives the event in time depends on the
 * delay.
 */
class BatsDelayedAction :
    CommandDetector(
        "fixed-wait",
        "The outcome depends on the time, because a command runs in the background after a fixed delay. " +
            "Trigger the event when the code waits for it."
    ) {
    override val severity = Severity.WARNING
    override val standIn get() = true

    override val substituted = true

    override fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean =
        command.runs("sleep") && command.arguments.isNotEmpty() && command.statement.background &&
            !file.loops.polling(command.start)
}

/**
 * `neverfail-test`: a check that compares a value with itself, such as `[ "$output" = "$output" ]` or
 * `assert_equal "$status" "$status"`, and holds whatever the command did.
 */
class BatsSelfComparison :
    CommandDetector(
        "neverfail-test",
        "The check never fails, because it compares a value with itself. Compare with the expected value."
    ) {
    override fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean {
        val arguments = command.arguments.map { file.text.substring(it.start, it.end) }
        val operands =
            when (command.name) {
                "[" -> arguments.takeIf { it.lastOrNull() == "]" }?.dropLast(1)?.takeIf { it.size == 3 }
                "test" -> arguments.takeIf { it.size == 3 }
                "[[" -> arguments.takeIf { it.lastOrNull() == "]]" }?.dropLast(1)?.takeIf { it.size == 3 && exact(it) }
                else -> null
            }
        val compared =
            if (command.name == "assert_equal" && arguments.size == 2) {
                arguments
            } else {
                operands?.takeIf { it[1] in HOLDING }?.let { listOf(it[0], it[2]) }
            }
        return !command.statement.negated && compared != null && normalize(compared[0]) == normalize(compared[1])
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

/** `flaky-test`: `BATS_TEST_RETRIES` runs a failed test again, so a flaky test passes. */
class BatsRetry :
    PatternDetector(
        "flaky-test",
        PROFILE,
        """\bBATS_TEST_RETRIES=["']?[1-9]""",
        "A retry hides a flaky test. Remove BATS_TEST_RETRIES, and fix the cause of the flakiness."
    )

/**
 * `flaky-test`: a call of `date` that reads the clock or depends on the time zone, as the first command of a command
 * substitution at any depth. A read that only limits a polling loop does not count, as for
 * [de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector].
 */
class BatsClock : Detector {
    override val rule = "flaky-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING
    override val standIn get() = true

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        file.shellTree.substitutions
            .mapNotNull { [substitution, first] -> first?.takeIf { it.runs("date") }?.let { substitution to it } }
            .filter { [substitution, date] -> Dates.uncontrolled(date) && !Deadlines.limits(file, substitution.start) }
            .map { [_, date] -> DetectorIssue(file.lineOf(date.start), MESSAGE) }
            .distinct()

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
 * `fragile-test`: a stub that reads an argument by its position from the end, such as
 * `${@: -2:1}`, in code or in a double-quoted string. The detector also scans support files, such as a stub script
 * without an extension that a test puts on the path.
 */
class BatsPositionalArguments : SupportDetector {
    override val rule = "fragile-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        POSITION
            .findAll(file.text)
            .filter { DollarSigns.expanded(file, it.range.first) }
            .map { DetectorIssue(file.lineOf(it.range.first), MESSAGE) }
            .distinct()
            .toList()

    private companion object {
        private val POSITION = Regex("""\$\{[@*]:\s*-\d""")
        const val MESSAGE = "A stub reads arguments by position. Reordering the flags fails the test."
    }
}
