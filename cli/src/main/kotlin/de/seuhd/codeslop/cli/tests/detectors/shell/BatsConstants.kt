package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.shell.ShellParameter
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.detectors.common.Limits

private const val PROFILE = "shell/bats"

/**
 * `production-logic-in-test`: the test uses a limit constant of a production script that it sources as a boundary
 * value, such as `$((CACHE_SECONDS + 1))` after `source "$ROOT/mac/agent.sh"`. A boundary value is a read in
 * arithmetic or in a check, but not in a substitution that builds the expected value of a check. The argument of an
 * action, such as `advance_clock "$CACHE_SECONDS"`, is one when a check follows before the next read. `prefixes` adds
 * limit names.
 */
class BatsBoundaryConstant : Detector {
    override val rule = "production-logic-in-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val constants = constants(file, context)
        if (constants.isEmpty()) return emptyList()
        val commands = file.shellTree.commands
        val reads =
            commands
                .flatMap { command -> command.parameters.filter { it.name in constants }.map { command to it } }
                .filterNot { [command, read] -> set(commands, command, read) }
        val boundaries = ShellBoundaries(file, commands, reads.map { it.second.offset })
        return reads
            .filter { [command, read] -> boundaries.boundary(command, read) }
            .groupBy({ file.lineOf(it.second.offset) }, { it.second.name })
            .map { [line, names] -> DetectorIssue(line, message(names.distinct(), constants)) }
    }

    private fun constants(
        file: SourceFile,
        context: ScanContext
    ): Map<String, String> {
        val prefixes = context.ruleConfig(rule).strings("prefixes").orEmpty()
        return SourcedScripts
            .of(file, context)
            .flatMap { path -> ScriptConstants.of(context)[path].orEmpty().map { it to path } }
            .filter { [name, _] -> Limits.limit(name, prefixes) }
            .toMap()
    }

    private fun set(
        commands: List<ShellCommand>,
        command: ShellCommand,
        read: ShellParameter
    ): Boolean {
        val owner = command.statement.owner ?: return false
        return commands.any { it.statement.owner === owner && it.start < command.start && read.name in it.assigned }
    }

    private fun message(
        names: List<String>,
        constants: Map<String, String>
    ): String {
        val scripts = names.map { constants.getValue(it) }.distinct()
        return "The test takes the limit ${names.joinToString(" and ")} from the production code " +
            "${scripts.joinToString(" and ")}, which lets a wrong value pass. Write the expected value as a literal."
    }
}

internal object SourcedScripts {
    /**
     * The production scripts that [file] can source, that is, the scripts that [file] or a test file that it loads
     * passes to `source`, `.`, or `load` ([de.seuhd.codeslop.cli.lang.LanguageAdapter.loads]).
     */
    fun of(
        file: SourceFile,
        context: ScanContext
    ): Set<String> {
        val patterns =
            context.functions.testDirectories(file).flatMap { testDirectory ->
                context.functions.files(file, testDirectory).flatMap { it.language.loads(it, testDirectory) }
            }
        return context
            .production("shell")
            .map { it.path }
            .filter { path -> patterns.any { it.matches(path) } }
            .toSet()
    }
}

internal object ScriptConstants {
    private val ASSIGNMENT =
        Regex(
            """^(?:(?:readonly|export|(?:declare|typeset)\s+-[a-zA-Z]+)\s+)?""" +
                """([A-Z][A-Z0-9_]*)=(["']?)\d+\2[ \t]*(?:#.*)?$"""
        )

    /** The names that each production script assigns a number to at the start of a line, by path, once per scan. */
    fun of(context: ScanContext): Map<String, Set<String>> =
        context.shared("shell-constants") { context.production("shell").associate { it.path to names(it) } }

    private fun names(file: SourceFile): Set<String> =
        file.lines
            .zip(file.codeLines)
            .mapNotNull { [line, code] ->
                ASSIGNMENT
                    .matchEntire(line)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf { code.startsWith(line.substringBefore('=')) }
            }.toSet()
}

internal class ShellBoundaries(
    private val file: SourceFile,
    private val commands: List<ShellCommand>,
    reads: List<Int>
) {
    private val lines = reads.map(file::lineOf).sorted()

    fun boundary(
        command: ShellCommand,
        read: ShellParameter
    ): Boolean {
        val outer =
            if (command.statement.substitution == null) {
                command
            } else {
                commands.lastOrNull { it.statement.substitution == null && read.offset in it.start until it.end }
            }
        val check = outer != null && BatsTests.check(outer)
        return when {
            read.arithmetic || outer == null -> true
            outer !== command -> !check || !CheckOperands.expected(outer, read.offset)
            check -> true
            action(outer, read.offset) -> checked(outer, read.offset)
            else -> true
        }
    }

    private fun action(
        command: ShellCommand,
        offset: Int
    ): Boolean {
        val word = command.arguments.lastOrNull { it.start <= offset } ?: return false
        val statement = command.statement
        val plain = !statement.piped && statement.node.nodes("Redirs").isEmpty()
        return plain && WHOLE.matches(file.text.substring(word.start, word.end))
    }

    private fun checked(
        command: ShellCommand,
        offset: Int
    ): Boolean {
        val owner = command.statement.owner ?: return false
        val line = file.lineOf(offset)
        val next = lines.firstOrNull { it > line } ?: Int.MAX_VALUE
        return commands.any {
            it.statement.owner === owner && it.statement.substitution == null && BatsTests.check(it) &&
                file.lineOf(it.start) in line + 1..next
        }
    }

    private companion object {
        private val WHOLE = Regex("""^"?\$\{?[A-Za-z_][A-Za-z0-9_]*}?"?$""")
    }
}

internal object CheckOperands {
    private val OPERATORS = setOf("==", "=", "!=", "=~", "<", ">", "-eq", "-ne", "-lt", "-le", "-gt", "-ge")
    private val TESTS = setOf("[", "[[", "test")
    private val ALIKE = setOf("cmp", "diff")

    /**
     * Whether [offset] is in the expected value of the check [command]: the part after the operator in `[`, `[[`, or
     * `test`, the second argument of `assert_equal`, or any argument of another check, such as `grep`. The two
     * operands of `cmp` and `diff` are alike, such as a file and a process substitution, so neither is expected.
     */
    fun expected(
        command: ShellCommand,
        offset: Int
    ): Boolean {
        val index = command.arguments.indexOfLast { it.start <= offset }
        return when (command.name) {
            in TESTS -> command.arguments.take(maxOf(index, 0)).any { it.value in OPERATORS }
            "assert_equal" -> index == 1
            in ALIKE -> false
            else -> true
        }
    }
}
