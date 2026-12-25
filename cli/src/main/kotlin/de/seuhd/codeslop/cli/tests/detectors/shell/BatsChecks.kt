package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.shell.ShellStatement
import de.seuhd.codeslop.cli.lang.shell.Shfmt
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.PhraseIndex
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.AssertedTexts
import de.seuhd.codeslop.cli.tests.detectors.common.Deadlines

private const val PROFILE = "shell/bats"

/**
 * `neverfail-test`: a check in a test on the left of `||` whose right side succeeds, such as `true` in
 * `[ "$status" -eq 0 ] || true` or `grep -q x log && echo ok || true`. A check is a test command, such as `[`, `[[`,
 * `((`, or `test`, an assertion of bats-assert, or `grep -q`. A cleanup, such as `kill "$pid" || true`, and a guard in
 * a function, such as `[[ -n $x ]] || return 0`, stay allowed.
 */
class BatsSwallowedCheck : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        file.shellTree.tests
            .asSequence()
            .flatMap { BatsTests.statements(file, it) }
            .filter { it.operator == ShellStatement.OR && it.right?.first?.let(BatsTests::succeeds) == true }
            .flatMap { list ->
                list.left
                    ?.exposed
                    .orEmpty()
                    .mapNotNull { it.command }
                    .filter(::check)
            }.map { DetectorIssue(file.lineOf(it.start), MESSAGE) }
            .distinct()
            .sortedBy { it.line }
            .toList()

    private fun check(command: ShellCommand): Boolean {
        val name = command.name
        val words = command.arguments.map { it.value.orEmpty() }
        return name in setOf("[", "[[", "((", "test") || name.startsWith("assert") || name.startsWith("refute") ||
            (name == "grep" && words.any(::quiet))
    }

    private fun quiet(argument: String): Boolean =
        argument == "--quiet" || argument == "--silent" || (SHORT_OPTIONS.matches(argument) && 'q' in argument)

    private companion object {
        private val SHORT_OPTIONS = Regex("""^-[A-Za-z]+$""")
        const val MESSAGE =
            "The check passes also when it fails, because the command after || succeeds. Run the check on a line of " +
                "its own."
    }
}

/**
 * `neverfail-test`: a negated statement in a test or a function of a Bats file that does not give the status of its
 * body, such as `! grep -q x log` in a branch of `case` or `if`, before `&&`, or in a function. ShellCheck reports a
 * negated statement of the body of a test itself (SC2314, SC2315), and one in a file that is no Bats file (SC2251). A
 * negation before `||` lets the right side handle the failure, as `|| false` does.
 */
class BatsIgnoredNegation : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        if (Shfmt.dialect(file.path, file.text) != "bats") return emptyList()
        val tree = file.shellTree
        val handled =
            tree.statements
                .filter { it.operator == ShellStatement.OR }
                .mapNotNull { it.left }
                .toSet()
        val top =
            tree.tests
                .filter { it.declaration.type == "TestDecl" }
                .flatMap { test ->
                    test.body
                        .node("Cmd")
                        ?.nodes("Stmts")
                        .orEmpty()
                        .map { it.start }
                }.toSet()
        return tree.bodies
            .asSequence()
            .flatMap { BatsTests.statements(file, it) }
            .filter { it.negated && !it.last && !it.condition && it.substitution == null && it !in handled }
            .filter { it.parent != null || it.start !in top }
            .map { DetectorIssue(file.lineOf(it.start), MESSAGE) }
            .distinct()
            .toList()
    }

    private companion object {
        const val MESSAGE =
            "The negation never fails, because bats ignores the status of a negated command unless it ends the " +
                "test. Use run ! with the command, or append || false."
    }
}

/**
 * `neverfail-test`: `local`, `export`, `readonly`, `declare`, or `typeset` in a test or a function with a command
 * substitution inside another expansion of a value or in an array, such as `local end=$(($(date +%s) + 60))`, which
 * returns the status of the declaration and hides that of the command. ShellCheck reports a substitution that is a part
 * of the value itself, also in double quotes (SC2155).
 */
class BatsMaskedStatus : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        var end = -1
        val starts =
            file.shellTree.substitutions
                .asSequence()
                .map { it.first }
                .sortedBy { it.start }
                .filter { substitution -> (substitution.start >= end).also { if (it) end = substitution.end } }
                .filter { it.type == "CmdSubst" }
                .map { it.start }
                .toList()
        return file.shellTree.commands
            .filter { it.name in DECLARATIONS && it.statement.owner != null }
            .filter { command ->
                val direct = command.arguments.flatMap { it.substitutions }.toSet()
                val first = starts.binarySearch(command.start).let { if (it < 0) -it - 1 else it }
                starts.subList(first, starts.size).takeWhile { it < command.end }.any { it !in direct }
            }.map { DetectorIssue(file.lineOf(it.start), MESSAGE) }
            .distinct()
    }

    private companion object {
        private val DECLARATIONS = setOf("local", "export", "readonly", "declare", "typeset")
        const val MESSAGE =
            "The declaration returns its own status and hides the status of the command substitution. A failed " +
                "command does not fail the test. Declare the variable first, and assign it on a line of its own."
    }
}

/**
 * `neverfail-test`: `! grep` as the last statement of the body of a test or a function, outside a compound. It also
 * passes when grep fails with status 2 on an error, such as a missing file, while `run -1 grep` passes only on no
 * match. `run ! grep`, which bats-core and ShellCheck recommend, is no finding. ShellCheck reports a `!` that does not
 * end the test (SC2314).
 */
class BatsNegatedGrep : Detector {
    override val profile = PROFILE
    override val rule = "neverfail-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        file.shellTree.bodies
            .asSequence()
            .mapNotNull { body ->
                body.body
                    .node("Cmd")
                    ?.nodes("Stmts")
                    ?.lastOrNull()
                    ?.start
            }.flatMap { start -> file.shellTree.statements.filter { it.start == start && it.parent == null } }
            .filter { it.negated && it.command?.runs("grep") == true }
            .map { DetectorIssue(file.lineOf(it.start), MESSAGE) }
            .distinct()
            .toList()

    private companion object {
        const val MESSAGE =
            "The negation also passes when grep fails with status 2 on an error, such as a missing file. " +
                "Use run -1 grep, which passes only when no line matches."
    }
}

/**
 * `flaky-test`: a check that reads `SECONDS`, the seconds since the start of the shell, such as `((SECONDS < 10))`,
 * also as the condition of `if` or `while`, so its result depends on how long the run takes. A read that only limits a
 * polling loop does not count ([Deadlines]).
 */
class BatsElapsedSeconds :
    CommandDetector(
        "flaky-test",
        "The check fails on a slow machine, because it reads SECONDS, the seconds since the shell started."
    ) {
    override val severity = Severity.WARNING
    override val standIn get() = true

    override fun matches(
        file: SourceFile,
        command: ShellCommand
    ): Boolean {
        val check = command.name in setOf("[", "[[", "((", "test")
        val read = SECONDS.find(file.text.substring(command.start, command.end))?.range?.first
        return check && read != null && !Deadlines.limits(file, command.start + read)
    }

    private companion object {
        private val SECONDS = Regex("""\bSECONDS\b""")
    }
}

/**
 * `fragile-test`: a check that the output of `run` lacks a text that the production code spells out with
 * at least three words, such as `[[ $output != *"the import stopped"* ]]`. A reworded log message passes the check.
 */
class BatsAbsentLogLine : Detector {
    override val rule = "fragile-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val production by lazy { context.phraseIndex(file.language.id, MIN_WORDS) }
        return file.shellTree.commands
            .filter { command -> absent(file, command).any { spelled(it, production) } }
            .map { DetectorIssue(file.lineOf(it.start), MESSAGE) }
            .distinct()
    }

    private fun spelled(
        text: String,
        production: PhraseIndex
    ): Boolean = Phrases.words(text) >= MIN_WORDS && production.spells(text)

    private fun absent(
        file: SourceFile,
        command: ShellCommand
    ): List<String> {
        val words = command.words.map { file.text.substring(it.start, it.end) }
        val negation = words.indexOf("!=")
        val output = command.words.getOrNull(negation - 1)?.let { BatsTests.readsRun(command, it) } == true
        return if (command.name == "[[" && output) {
            QUOTED
                .findAll(
                    words.getOrNull(negation + 1).orEmpty()
                ).map { Phrases.normalize(it.groupValues[1]) }
                .toList()
        } else {
            emptyList()
        }
    }

    private companion object {
        const val MIN_WORDS = AssertedTexts.PRODUCTION_TEXT_MIN_WORDS
        private val QUOTED = Regex(""""([^"$]+)"""")
        const val MESSAGE = "The test proves that nothing happened by the absence of a log text. Assert the state."
    }
}
