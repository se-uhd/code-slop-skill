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
 * `boundary-from-production-constant`: the test reads a constant of a limit of a production script that it sources,
 * such as `$((CACHE_SECONDS + 1))` after `source "$ROOT/mac/agent.sh"`. A constant is a number that the script assigns
 * to a name of a limit at the start of a line. A read is an expansion in the code or in double quotes, or a name in an
 * arithmetic expansion, unless the test or the function sets the name before. `prefixes` adds names of limits.
 */
class BatsConstraintConstant : Detector {
    override val rule = "boundary-from-production-constant"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val constants = constants(file, context)
        if (constants.isEmpty()) return emptyList()
        val bodies = BatsTests.tests(file) + BatsTests.functions(file).values
        return ConstantReads
            .of(file, constants.keys)
            .filterNot { set(file, bodies, it) }
            .groupBy({ it.line }, { it.name })
            .map { (line, names) -> Finding(line, message(names.distinct(), constants)) }
            .sortedBy { it.line }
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
        return body.lines.any { it < read.line && assignment.containsMatchIn(file.codeLines[it - 1]) }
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
        if (globs.isEmpty()) return emptySet()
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
                .firstOrNull { !EXPANSION.containsMatchIn(name) && context.read(it) != null }
        val text = path?.takeIf { seen.add(it) }?.let(context::read)
        return if (path == null ||
            text == null
        ) {
            emptyList()
        } else {
            sources(SourceFile(path, file.language, text), context, seen)
        }
    }

    private fun glob(word: String): Glob {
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
            .withIndex()
            .mapNotNull { (index, line) ->
                val start = file.startOf(index + 1)
                val outside = file.comments.none { start in it.range } && file.strings.none { start in it.range }
                ASSIGNMENT
                    .matchEntire(line)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf { outside }
            }.toSet()
}

internal object ConstantReads {
    /** A read of the constant [name] at [line]. */
    data class Read(
        val name: String,
        val line: Int
    )

    private val EXPANSION = Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)""")
    private val ARITHMETIC = Regex("""(?<!\()\(\(""")
    private val NAME = Regex("""(?<![\w$])([A-Za-z_][A-Za-z0-9_]*)(?!\w)(?!\s*(?:[-+*/%&|^]|<<|>>)?=(?!=))""")

    /** The reads of [names] in [file]: each expansion in the code or in double quotes, and each name in `((...))`. */
    fun of(
        file: SourceFile,
        names: Set<String>
    ): List<Read> {
        val expansions =
            EXPANSION
                .findAll(file.text)
                .filter { it.groupValues[1] in names && ShellExpansions.expanded(file, it.range.first) }
                .map { Read(it.groupValues[1], file.lineOf(it.range.first)) }
        val arithmetic =
            ARITHMETIC.findAll(file.code).flatMap { match ->
                val open = match.range.first
                val close = file.closing(open)
                val inside = if (close < 0) emptySequence() else NAME.findAll(file.code.substring(open, close))
                inside
                    .filter { it.groupValues[1] in names }
                    .map { Read(it.groupValues[1], file.lineOf(open + it.range.first)) }
            }
        return (expansions + arithmetic).toList()
    }
}
