package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.BoundaryValues
import de.seuhd.codeslop.cli.tests.detectors.common.Limits
import de.seuhd.codeslop.cli.tests.detectors.common.TestifyAssertions

/**
 * `production-logic-in-test` as a warning: the test takes a boundary value (`BoundaryValues`) from a limit constant
 * that the production code of its package, or of a package of the repository that it imports, declares with `const`,
 * such as `maxTitleRunes` in `strings.Repeat("x", maxTitleRunes+1)`. The option `prefixes` adds name prefixes that mark
 * a limit. An argument of a log line or of a failure message is no boundary value, and neither is a name that the test
 * file declares.
 */
class GoBoundaryConstant : Detector {
    override val rule = "production-logic-in-test"
    override val profile = "go/testing"
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val prefixes = context.ruleConfig(rule).strings("prefixes").orEmpty()
        val tokens = file.tokens
        val words = tokens.indices.filter { tokens.word(it) != null && it !in file.imports.statements }
        val limits = words.map { tokens[it].text }.distinct().filter { Limits.limit(it, prefixes) }
        if (limits.isEmpty()) return emptyList()
        val names = limits.toSet() - declared(tokens).toSet()
        val reads = words.filter { tokens[it].text in names }.mapNotNull { read(file, context, it) }
        val values = BoundaryValues(file, reads.map { it.first }, CHECKS)
        val messages = messages(file)
        return reads
            .filter { it.first !in messages }
            .filter { values.boundary(it.first, it.last) }
            .map { DetectorIssue(tokens.line(it.last), message(tokens[it.last].text)) }
            .distinct()
    }

    private fun messages(file: SourceFile): Set<Int> {
        val own =
            file.calls
                .filter { MESSAGE.matches(it.simpleName) }
                .flatMap { it.link.calls }
                .map(file.tokens::group)
        return (own + TestifyAssertions.messages(file)).flatten().toSet()
    }

    private fun declared(tokens: Tokens): List<String> =
        tokens.indices.flatMap { index ->
            when {
                tokens.isSymbol(index, ":=") -> {
                    listed(tokens, index - 1, -1)
                }

                tokens.isWord(index, "var", "const") -> {
                    GoPackages.declarations(tokens, index).flatMap { listed(tokens, it, 1) }
                }

                tokens.isWord(index, "func") -> {
                    parameters(tokens, index)
                }

                else -> {
                    emptyList()
                }
            }
        }

    private fun listed(
        tokens: Tokens,
        first: Int,
        step: Int
    ): List<String> =
        generateSequence(first) { name -> (name + 2 * step).takeIf { tokens.isSymbol(name + step, ",") } }
            .mapNotNull(tokens::word)
            .toList()

    private fun parameters(
        tokens: Tokens,
        function: Int
    ): List<String> =
        tokens
            .forward(function + 1)
            .takeWhile { tokens[it].text !in HEADER_ENDS && !GoPackages.separated(tokens, it) }
            .flatMap(tokens::arguments)
            .mapNotNull { tokens.word(it.first) }
            .toList()

    private fun read(
        file: SourceFile,
        context: ScanContext,
        index: Int
    ): IntRange? {
        val tokens = file.tokens
        val start = if (tokens.isSymbol(index - 1, ".")) index - 2 else index
        val directory =
            when {
                start == index -> GoPackages.directory(file).takeUnless { external(tokens) || names(tokens, index) }
                tokens.isSymbol(start - 1, ".") -> null
                else -> tokens.word(start)?.takeIf(file.imports::binds)?.let { imported(file, context, it) }
            }
        val constant = directory != null && tokens[index].text in GoPackages.constants(context)[directory].orEmpty()
        return (start..index).takeIf { constant }
    }

    private fun external(tokens: Tokens): Boolean = tokens.isWord(0, "package") && tokens[1].text.endsWith("_test")

    private fun names(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val key =
            tokens.isSymbol(index + 1, ":") && (tokens.isSymbol(index - 1, "{") || tokens.isSymbol(index - 1, ","))
        val typed = tokens.word(index + 1) != null && tokens.line(index + 1) == tokens.line(index)
        return key || typed
    }

    private fun imported(
        file: SourceFile,
        context: ScanContext,
        name: String
    ): String? = GoPackages.directory(context, file.imports.resolve(name))

    private fun message(name: String) =
        "The test takes the limit $name from the production code, which lets a wrong value of $name pass. " +
            "Write the expected value as a literal."

    private companion object {
        private val CHECKS =
            BoundaryValues.Checks(
                Regex("""^(?:(?:assert|require|check|expect|verify)\w*|Error|Errorf|Fatal|Fatalf|Fail|FailNow)$"""),
                operands = true
            )

        // External: https://go.dev/ref/spec#Function_types a function type has no body, so a value, the next parameter,
        // or the next line can follow it
        private val HEADER_ENDS = setOf("{", "=", ",", ":")
        private val MESSAGE = Regex("""^(?:Error|Fatal|Skip|Log|Print)(?:f|ln)?$""")
    }
}

internal object GoPackages {
    private val MODULE = Regex("""(?m)^module[ \t]+"?([^\s"]+)""")
    private const val MODULE_FILE = "go.mod"

    /** The directory of [file] relative to the root, which holds one package and is empty for the root. */
    fun directory(file: SourceFile): String = file.path.substringBeforeLast('/', "")

    /** The directory of the package with the import path [path] in a module of the repository, or null. */
    fun directory(
        context: ScanContext,
        path: String
    ): String? =
        modules(context)
            .filterKeys { path == it || path.startsWith("$it/") }
            .maxByOrNull { it.key.length }
            ?.let { [module, root] -> (root + path.removePrefix(module)).removePrefix("/") }

    /** The constants in the production code of each package by its directory, read once per scan. */
    fun constants(context: ScanContext): Map<String, Set<String>> =
        context.shared("go-constants") {
            context.production("go").groupBy(::directory).mapValues { [_, files] -> files.flatMap(::constants).toSet() }
        }

    private fun modules(context: ScanContext): Map<String, String> =
        context.shared("go-modules") {
            context.repositoryFiles
                .filter { it.substringAfterLast('/') == MODULE_FILE }
                .mapNotNull { file ->
                    val module =
                        context
                            .read(file)
                            ?.let(MODULE::find)
                            ?.groupValues
                            ?.get(1)
                    module?.let { it to file.substringBeforeLast('/', "") }
                }.toMap()
        }

    private fun constants(file: SourceFile): List<String> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "const") && tokens.enclosing(it) == null }
            .flatMap { declarations(tokens, it) }
            .flatMap { names(tokens, it) }
    }

    /** The start of each declaration after the word `const` or `var` at [index], also in a group in parentheses. */
    fun declarations(
        tokens: Tokens,
        index: Int
    ): List<Int> {
        val open = index + 1
        if (!tokens.isSymbol(open, "(")) return listOf(open)
        return tokens.inside(open).filter {
            tokens.enclosing(it) == open && (it == open + 1 || separated(tokens, it))
        }
    }

    private fun names(
        tokens: Tokens,
        start: Int
    ): List<String> {
        val names =
            generateSequence(start.takeIf { tokens.word(it) != null }) { name ->
                (name + 2).takeIf { tokens.isSymbol(name + 1, ",") && tokens.word(it) != null }
            }
        val value =
            names
                .lastOrNull()
                ?.let { (it + 1 until tokens.size).takeWhile { index -> !separated(tokens, index) } }
                .orEmpty()
                .dropWhile { !tokens.isSymbol(it, "=") }
                .drop(1)
        val number = value.isNotEmpty() && tokens[value.first()].kind != Token.Kind.STRING
        val enumeration = value.any { tokens.isWord(it, "iota") }
        return if (number && !enumeration) names.mapNotNull(tokens::word).toList() else emptyList()
    }

    /** Whether the token at [index] starts a statement, after a semicolon or after a line that ends one. */
    fun separated(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val last = tokens[index - 1]
        // External: https://go.dev/ref/spec#Semicolons a line ends after a name, a literal, or a closing bracket
        val ended = last.kind != Token.Kind.SYMBOL || last.text in setOf(")", "]", "}")
        return last.isSymbol(";") || (ended && tokens.line(index) != tokens.line(index - 1))
    }
}
