package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "shell/bats"

/** The bodies of the `@test` blocks and of the functions of a bats file, and its commands. */
internal object BatsTests {
    /** The lines of a body, from the line after its opening brace to the line before its closing brace. */
    data class Test(
        val lines: List<Int>
    )

    private val function = Regex("""^\s*(?:function\s+([\w:-]+)|([\w:-]+)\s*\(\s*\))\s*\{?\s*$""")
    private val runVariable = Regex("""\$\{?(?:status|output|lines|stderr)\b""")
    private val prints = setOf("echo", "printf", "true", ":", "log")

    fun tests(file: SourceFile): List<Test> = blocks(file).filter { it.first == null }.map { it.second }

    /** The functions that the file defines at the top level, by name. */
    fun functions(file: SourceFile): Map<String, Test> =
        blocks(file).mapNotNull { (name, body) -> name?.let { it to body } }.toMap()

    /** The `@test` blocks with a null name and the top-level functions with their names. */
    private fun blocks(file: SourceFile): List<Pair<String?, Test>> {
        val blocks = mutableListOf<Pair<String?, Test>>()
        var open: Block? = null
        file.codeLines.forEachIndexed { index, line ->
            val current = open
            when {
                current == null -> {
                    open = header(line)
                }

                line.startsWith("}") -> {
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

    /** The block that [line] opens: a `@test`, or a function at the top level. */
    private fun header(line: String): Block? {
        val trimmed = line.trim()
        val declared = function.matchEntire(line)
        return when {
            trimmed.startsWith("@test") && trimmed.endsWith("{") -> {
                Block(null)
            }

            declared != null && !line.first().isWhitespace() -> {
                Block(
                    declared.groupValues[1].ifEmpty { declared.groupValues[2] }
                )
            }

            else -> {
                null
            }
        }
    }

    /** A block while it is read: its lines, without the functions that it defines. */
    private class Block(
        val name: String?
    ) {
        val lines = mutableListOf<Int>()
        private var skipDepth = 0

        /** Whether a function was declared without its brace, which opens on the next line. */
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

    /** Whether [command] checks something, such as `[ ... ]`, `assert_output`, or `grep`. */
    fun check(command: ShellCommands.Command): Boolean {
        val name = command.name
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

    /** Whether [commands] read the status or the output of `run`. */
    fun readsRun(commands: List<ShellCommands.Command>): Boolean = commands.any { runVariable.containsMatchIn(it.text) }

    /** Whether [commands], a pipeline, only prints. */
    fun printsOnly(commands: List<ShellCommands.Command>): Boolean =
        commands.size == 1 && commands.single().name in prints

    /** The pipelines of a line: the commands joined by `|`, each with the operator after its last command. */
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
 * T11: bats ignores the status of a check in an `&&` list unless it is the last command of the test, and Bash before
 * 4.1 does not end a test on a failed `[[ ]]` or `(( ))` unless it is the last command or `|| false` follows it. The
 * second case applies only when `[tests.bats] bash` names a Bash before 4.1 that runs the tests.
 */
class BatsCheckBeforeAnd : Detector {
    override val rule = "T11"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = ShellCommands(file)
        val bodies = BatsTests.tests(file) + BatsTests.functions(file).values
        val oldBash = context.config.string("tests.bats.bash")?.let(::beforeFourOne) == true
        return bodies
            .flatMap { body ->
                body.lines.dropLast(1).mapNotNull { line ->
                    val pipelines = BatsTests.pipelines(commands.commands(line))
                    when {
                        ignored(pipelines) -> Finding(line, AND)
                        oldBash && conditional(pipelines) -> Finding(line, OLD_BASH)
                        else -> null
                    }
                }
            }.distinct()
    }

    /** Whether a check in [pipelines] comes before `&&`, where its status is ignored. */
    private fun ignored(pipelines: List<List<ShellCommands.Command>>): Boolean =
        pipelines.zipWithNext().any { (left, right) ->
            val check = BatsTests.check(left.last())
            left.last().operator == "&&" && check && (BatsTests.readsRun(left) || BatsTests.check(right.first()))
        }

    /** Whether [version], such as `3.2` or `5.2.21`, is a Bash before 4.1. */
    private fun beforeFourOne(version: String): Boolean {
        val (major, minor) = (version.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)).take(2)
        return major < FOUR || (major == FOUR && minor < 1)
    }

    /** Whether the line starts with `[[ ]]` or `(( ))` and no `||` follows it. */
    private fun conditional(pipelines: List<List<ShellCommands.Command>>): Boolean {
        val first =
            pipelines
                .firstOrNull()
                ?.firstOrNull()
                ?.name
                .orEmpty()
        val conditional = first.startsWith("[[") || first.startsWith("((")
        return conditional && pipelines.none { pipeline -> pipeline.last().operator == "||" }
    }

    private companion object {
        const val AND =
            "bats ignores the status of a check before && unless it ends the test, so this check never fails. " +
                "Split it into its own line."
        const val OLD_BASH =
            "Bash before 4.1 ignores a failed [[ ]] or (( )) unless it ends the test. Append || false, or use [ ]."
        const val FOUR = 4
    }
}

/** T3: a `run` with a status and output that the test never reads. Printing them does not count as reading. */
class BatsUnreadRun : Detector {
    override val rule = "T3"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = ShellCommands(file)
        val functions = BatsTests.functions(file)
        val readers =
            functions.filterValues { body -> body.lines.any { reads(commands.commands(it), emptySet()) } }.keys
        return BatsTests.tests(file).flatMap { test ->
            test.lines
                .withIndex()
                .filter { (_, line) -> runs(commands.commands(line)) }
                .mapNotNull { (position, line) ->
                    val rest = test.lines.drop(position + 1).takeWhile { !runs(commands.commands(it)) }
                    if (rest.none { reads(commands.commands(it), readers) }) Finding(line, MESSAGE) else null
                }
        }
    }

    private fun runs(commands: List<ShellCommands.Command>): Boolean {
        val first = commands.firstOrNull() ?: return false
        val argument = first.arguments.firstOrNull().orEmpty()
        return first.name == "run" && argument != "!" && !Regex("""^-\d""").matches(argument)
    }

    private fun reads(
        commands: List<ShellCommands.Command>,
        readers: Set<String>
    ): Boolean =
        commands.any { it.name.startsWith("assert") || it.name.startsWith("refute") || it.name in readers } ||
            BatsTests.pipelines(commands).any { BatsTests.readsRun(it) && !BatsTests.printsOnly(it) }

    private companion object {
        const val MESSAGE = "The test never reads the status or the output of run, so the command cannot fail the test."
    }
}

/** A detector that reports each line of a bats file with a command that [matches] accepts. */
abstract class CommandDetector(
    final override val rule: String,
    private val message: String
) : Detector {
    final override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val commands = ShellCommands(file)
        return commands.lines.indices
            .filter { index -> commands.commands(index + 1).any { matches(file, it) } }
            .map { Finding(it + 1, message) }
    }

    protected abstract fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean
}

/** N5: `skip` without a reason, also with an empty one. */
class BatsSkipWithoutReason : CommandDetector("N5", "A skip without a reason. Pass the reason.") {
    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean = command.name == "skip" && command.arguments.all { it.trim('"', '\'').isBlank() }
}

/** I5: `sleep` with any duration, outside a loop that polls for a condition. */
class BatsSleep :
    CommandDetector(
        "I5",
        "A fixed sleep makes the test slow and flaky. Wait for the condition in a loop with a deadline."
    ) {
    override fun matches(
        file: SourceFile,
        command: ShellCommands.Command
    ): Boolean = command.name == "sleep" && command.arguments.isNotEmpty() && !file.loops.polling(command.offset)
}

/** F6: `BATS_TEST_RETRIES` runs a failed test again, so a flaky test passes. */
class BatsRetry :
    PatternDetector(
        "F6",
        PROFILE,
        """\bBATS_TEST_RETRIES=["']?[1-9]""",
        "A retry hides a flaky test. Remove BATS_TEST_RETRIES, and fix the cause of the flakiness."
    )

/** N6: the tag `bats:focus` in a comment `# bats test_tags=` or `# bats file_tags=` runs the tagged tests alone. */
class BatsFocusedTest : Detector {
    override val rule = "N6"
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

class BatsClock :
    PatternDetector("F2", PROFILE, """\$\(\s*date\b""", "The test reads the wall clock.", Severity.CANDIDATE)

class BatsPositionalArguments :
    PatternDetector(
        "I12",
        PROFILE,
        """\$\{[@*]:\s*-\d""",
        "A stub reads arguments by position, so reordering the flags fails the test.",
        Severity.CANDIDATE
    )
