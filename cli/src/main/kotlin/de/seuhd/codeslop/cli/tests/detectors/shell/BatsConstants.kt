package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.detectors.common.Limits
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

private const val PROFILE = "shell/bats"

/**
 * `boundary-from-production-constant`: the test reads a constant of a limit of a production script that it sources as
 * a boundary value (`ShellBoundaries`), such as `$((CACHE_SECONDS + 1))` after `source "$ROOT/mac/agent.sh"`. A
 * constant is a number that the script assigns to a name of a limit at the start of a line. A read is an expansion in
 * the code or in double quotes, or a name in an arithmetic expansion, unless the test or the function sets the name
 * before. `prefixes` adds names of limits.
 */
class BatsConstraintConstant : Detector {
    override val rule = "boundary-from-production-constant"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val constants = constants(file, context)
        val bodies = BatsTests.tests(file) + BatsTests.functions(file).values
        val reads = ConstantReads.of(file, constants.keys).filterNot { set(file, bodies, it) }
        val boundaries = ShellBoundaries(file, bodies, reads)
        return reads
            .filter(boundaries::boundary)
            .groupBy({ it.line }, { it.name })
            .map { (line, names) -> Finding(line, message(names.distinct(), constants)) }
    }

    private fun constants(
        file: SourceFile,
        context: ScanContext
    ): Map<String, String> {
        val prefixes = context.ruleConfig(rule).strings("prefixes").orEmpty()
        return SourcedScripts
            .of(file, context)
            .flatMap { path -> ScriptConstants.of(context)[path].orEmpty().map { it to path } }
            .filter { (name, _) -> Limits.limit(name, prefixes) }
            .toMap()
    }

    private fun set(
        file: SourceFile,
        bodies: List<BatsTests.Test>,
        read: ConstantReads.Read
    ): Boolean {
        val body = bodies.firstOrNull { read.line in it.lines } ?: return false
        val assignment = Regex(SETTER + Regex.escape(read.name) + """\+?=""")
        return body.lines.asSequence().filter { it < read.line }.any {
            assignment.containsMatchIn(
                file.codeLines[it - 1]
            )
        }
    }

    private fun message(
        names: List<String>,
        constants: Map<String, String>
    ): String {
        val scripts = names.map { constants.getValue(it) }.distinct()
        return "The test takes the limit ${names.joinToString(" and ")} from the production code " +
            "${scripts.joinToString(" and ")}, so a wrong value passes. Write the expected value as a literal."
    }

    private companion object {
        const val SETTER = """(?:^|[\s;&|(){}])(?:(?:local|export|readonly|declare|typeset)(?:\s+-\w+)*\s+)?"""
    }
}

internal object SourcedScripts {
    private val EXPANSION = Regex("""\$\{[^}]*}|\$\([^)]*\)|\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9@*#?$!-]|`[^`]*`""")
    private val TEST_DIR = Regex("""^\$\{?BATS_TEST_DIRNAME}?/""")

    /**
     * The production scripts that [file] can source. A path matches the word after a `source` or `.` command of [file],
     * or of a file that it loads with `load`, with each expansion as any name, such as `"$ROOT/mac/$1"`.
     */
    fun of(
        file: SourceFile,
        context: ScanContext
    ): Set<String> {
        val globs = sources(file, context, mutableSetOf(file.path)).map(::glob)
        return context
            .production("shell")
            .map { it.path }
            .filter { path -> globs.any { it.matches(path) } }
            .toSet()
    }

    private fun sources(
        file: SourceFile,
        context: ScanContext,
        seen: MutableSet<String>
    ): List<String> {
        val commands = ShellCommands(file)
        val all = commands.lines.indices.flatMap { commands.commands(it + 1) }
        val sourced = all.filter { it.name == "source" || it.name == "." }.mapNotNull { it.arguments.firstOrNull() }
        val loaded =
            all
                .filter { it.name == "load" }
                .mapNotNull { it.arguments.firstOrNull() }
                .flatMap { loaded(file, context, it, seen) }
        return sourced + loaded
    }

    private fun loaded(
        file: SourceFile,
        context: ScanContext,
        word: String,
        seen: MutableSet<String>
    ): List<String> {
        val name = TEST_DIR.replace(unquote(word), "")
        val dir = Path.of(file.path).parent ?: Path.of("")
        val path =
            listOf("$name.bash", name)
                .map { dir.resolve(it).normalize().invariantSeparatorsPathString }
                .firstOrNull { context.read(it) != null }
        val text = path?.takeIf { seen.add(it) }?.let(context::read)
        return if (path == null ||
            text == null
        ) {
            emptyList()
        } else {
            sources(SourceFile(path, file.language, text), context, seen)
        }
    }

    /**
     * The glob of the paths that the shell [word] names, with each expansion as any name and the leading segments that
     * are empty, `.`, `..`, or an expansion as any directories.
     */
    fun glob(word: String): Glob {
        val segments = unquote(word).split('/').map { EXPANSION.replace(it, "*") }
        val kept = segments.dropWhile { it in setOf("", ".", "..", "*") }.filter { it != "." }
        return Glob("**/" + kept.joinToString("/").ifEmpty { "*" })
    }

    private fun unquote(word: String): String = word.filterNot { it == '"' || it == '\'' }
}

internal object ScriptConstants {
    private val ASSIGNMENT =
        Regex(
            """^(?:(?:readonly|export|(?:declare|typeset)\s+-[a-zA-Z]+)\s+)?""" +
                """([A-Z][A-Z0-9_]*)=(["']?)\d+\2[ \t]*(?:#.*)?$"""
        )

    /** The names to which each production script assigns a number at the start of a line, by path, once per scan. */
    fun of(context: ScanContext): Map<String, Set<String>> =
        context.shared("shell-constants") { context.production("shell").associate { it.path to names(it) } }

    private fun names(file: SourceFile): Set<String> =
        file.lines
            .zip(file.codeLines)
            .mapNotNull { (line, code) ->
                ASSIGNMENT
                    .matchEntire(line)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf { code.startsWith(line.substringBefore('=')) }
            }.toSet()
}

internal object ConstantReads {
    /** A read of the constant [name] at [line] and [offset], in an arithmetic expansion when [arithmetic] is set. */
    data class Read(
        val name: String,
        val line: Int,
        val offset: Int,
        val arithmetic: Boolean
    )

    private val EXPANSION = Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)""")
    private val ARITHMETIC = Regex("""(?<!\()\(\(""")
    private val NAME = Regex("""(?<!\w)([A-Za-z_][A-Za-z0-9_]*)(?!\w)(?!\s*(?:[-+*/%&|^]|<<|>>)?=(?!=))""")

    /** The reads of [names] in [file]: each expansion in the code or in double quotes, and each name in `((...))`. */
    fun of(
        file: SourceFile,
        names: Set<String>
    ): List<Read> {
        val spans =
            ARITHMETIC
                .findAll(file.code)
                .map { it.range.first..file.closing(it.range.first) }
                .filter { !it.isEmpty() }
                .toList()
        val expansions =
            EXPANSION
                .findAll(file.text)
                .filter { it.groupValues[1] in names && ShellExpansions.expanded(file, it.range.first) }
                .map { Read(it.groupValues[1], file.lineOf(it.range.first), it.range.first, false) }
        val bare =
            spans.asSequence().flatMap { span ->
                NAME
                    .findAll(file.code.substring(span.first, span.last))
                    .filter { it.groupValues[1] in names }
                    .map { span.first + it.range.first to it.groupValues[1] }
                    .map { (offset, name) -> Read(name, file.lineOf(offset), offset, true) }
            }
        return (expansions + bare).toList()
    }
}

internal class ShellBoundaries(
    file: SourceFile,
    private val bodies: List<BatsTests.Test>,
    private val reads: List<ConstantReads.Read>
) {
    private val commands = ShellCommands(file)

    fun boundary(read: ConstantReads.Read): Boolean {
        val command = commands.commands(read.line).lastOrNull { it.offset <= read.offset }
        val span = command?.let { it.offset until it.end } ?: IntRange.EMPTY
        val inner = commands.substitutions(span).any { read.offset in it.offset until it.end }
        val check = command != null && BatsTests.check(command)
        return when {
            read.arithmetic || command == null -> true
            inner -> !check || !CheckOperands.expected(command, read.offset)
            check -> true
            action(command, read.offset) -> checked(read)
            else -> true
        }
    }

    private fun action(
        command: ShellCommands.Command,
        offset: Int
    ): Boolean {
        val index = CheckOperands.argument(command, offset)
        val whole = command.arguments.getOrNull(index)?.let(WHOLE::matches) == true
        return whole && command.operator != "|" && !REDIRECT.containsMatchIn(command.text)
    }

    private fun checked(read: ConstantReads.Read): Boolean {
        val body = bodies.firstOrNull { read.line in it.lines } ?: return false
        val next = reads.map { it.line }.filter { it > read.line }.minOrNull() ?: Int.MAX_VALUE
        return body.lines.asSequence().filter { it > read.line && it <= next }.any { line ->
            commands.commands(line).any(BatsTests::check)
        }
    }

    private companion object {
        private val WHOLE = Regex("""^"?\$\{?[A-Za-z_][A-Za-z0-9_]*}?"?$""")
        private val REDIRECT = Regex("""(?:^| )[0-9&]*>""")
    }
}

internal object CheckOperands {
    private val OPERATORS = setOf("==", "=", "!=", "=~", "<", ">", "-eq", "-ne", "-lt", "-le", "-gt", "-ge")
    private val TESTS = setOf("[", "[[", "test")

    /** The index of the argument of [command] that holds [offset], or -1 before the first argument. */
    fun argument(
        command: ShellCommands.Command,
        offset: Int
    ): Int = command.argumentSpans.indexOfLast { it.first <= offset }

    /**
     * Whether [offset] is in the expected value of the check [command]. That is the part after a comparison in `[`,
     * `[[`, or `test`, the second argument of `assert_equal`, and each argument of another check, such as `grep`.
     */
    fun expected(
        command: ShellCommands.Command,
        offset: Int
    ): Boolean {
        val index = argument(command, offset)
        return when (command.name) {
            in TESTS -> {
                command.arguments
                    .asSequence()
                    .take(maxOf(index, 0))
                    .any { it in OPERATORS }
            }

            "assert_equal" -> {
                index == 1
            }

            else -> {
                true
            }
        }
    }
}
