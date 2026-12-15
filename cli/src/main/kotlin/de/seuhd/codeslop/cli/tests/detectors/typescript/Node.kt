package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SupportDetector
import de.seuhd.codeslop.cli.tests.detectors.common.BoundaryValues
import de.seuhd.codeslop.cli.tests.detectors.common.Limits
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

private const val NODE = "typescript/node"

/**
 * `reaches-into-internals`: a double cast `as unknown as { ... }` to an object type that declares the member called
 * right after the cast, such as `(runtime as unknown as { control(): void }).control()`, which calls a private method.
 */
class NodeCastIntoInternals : Detector {
    override val rule = "reaches-into-internals"
    override val profile = NODE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "as") && tokens.isWord(it + 1, "unknown") && tokens.isWord(it + 2, "as") }
            .filter { reaches(tokens, it + CAST) }
            .map { Finding(tokens.line(it), MESSAGE) }
            .distinct()
    }

    private fun reaches(
        tokens: Tokens,
        type: Int
    ): Boolean {
        val close = tokens.partner(type)
        val member = tokens.getOrNull(close + 3)?.text.orEmpty()
        val call = tokens.isSymbol(close + 1, ")") && tokens.isSymbol(close + 2, ".") && tokens.isSymbol(close + 4, "(")
        return tokens.isSymbol(type, "{") && call &&
            (type until close).any { index ->
                tokens.isWord(index, member) && (tokens.isSymbol(index + 1, "(") || tokens.isSymbol(index + 1, ":"))
            }
    }

    private companion object {
        const val CAST = 3
        const val MESSAGE =
            "The test casts the object to a type of its own to reach a member that its type hides. Test through the " +
                "public members."
    }
}

/**
 * `double-discards-needed-data`: a parameter with a leading underscore in a member of a fake class that implements a
 * production interface, such as `compact = (_instructions: string, done: () => void) => ...` in
 * `class FakeHost implements Host`. The fake drops a value that the code under test passes, so no test can check it.
 */
class NodeFakeDiscards : SupportDetector {
    override val rule = "double-discards-needed-data"
    override val profile = NODE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "implements") && production(file, context, tokens, it + 1) }
            .flatMap { implements ->
                val body = (implements until tokens.size).firstOrNull { tokens.isSymbol(it, "{") }
                val members = body?.let { it until tokens.partner(it) } ?: IntRange.EMPTY
                members.filter { discarded(tokens, it) }.map { Finding(tokens.line(it), MESSAGE) }
            }.distinct()
    }

    private fun production(
        file: SourceFile,
        context: ScanContext,
        tokens: Tokens,
        index: Int
    ): Boolean {
        val name = tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.WORD }?.text ?: return false
        return productionModule(file, context, name) != null
    }

    private fun discarded(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val token = tokens[index]
        val parameter = tokens.isSymbol(index - 1, "(") || tokens.isSymbol(index - 1, ",")
        return token.kind == Token.Kind.WORD && token.text.length > 1 && token.text.startsWith("_") && parameter &&
            tokens.isSymbol(index + 1, ":")
    }

    private companion object {
        const val MESSAGE =
            "The fake drops a value that the code under test passes to it, so no test can check that value. Keep the " +
                "value and assert it where a rule needs it."
    }
}

/**
 * `boundary-from-production-constant`: the test uses a limit constant that it imports by name from a production module
 * of the repository as a boundary value (`BoundaryValues`), such as `MAX_FIELD_BYTES` from `../src/build.ts`. A limit
 * constant has a limit word in its name, such as `MAX` or `LIMIT`, or starts with a prefix from the option `prefixes`.
 */
class NodeBoundaryConstant : Detector {
    override val rule = "boundary-from-production-constant"
    override val profile = NODE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val prefixes = context.ruleConfig(rule).strings("prefixes").orEmpty()
        val tokens = file.tokens
        val reads =
            tokens.indices.filter { index ->
                val token = tokens[index]
                val reference = token.kind == Token.Kind.WORD && !tokens.isSymbol(index - 1, ".")
                reference && index !in file.imports.statements && CONSTANT.matches(token.text) &&
                    Limits.limit(token.text, prefixes) && productionModule(file, context, token.text) != null
            }
        return reads
            .filter { BoundaryValues.boundary(file, it, it, reads, expectedFirst = false) }
            .map { Finding(tokens.line(it), message(tokens[it].text)) }
            .distinct()
    }

    private fun message(name: String) =
        "The test takes the limit $name from the production code, so a wrong value of $name passes. Write the " +
            "expected value as a literal."

    private companion object {
        private val CONSTANT = Regex("""[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*""")
    }
}

private fun productionModule(
    file: SourceFile,
    context: ScanContext,
    name: String
): String? {
    val resolved = file.imports.resolve(name).takeIf { file.imports.binds(name) } ?: return null
    val module = resolved.removeSuffix(".${resolved.substringAfterLast('.')}")
    val relative = module.startsWith("./") || module.startsWith("../")
    val path =
        Path
            .of(file.path)
            .resolveSibling(module)
            .normalize()
            .invariantSeparatorsPathString
    val stem = path.substringBeforeLast('.')
    return listOf(path, "$stem.ts", "$path.ts")
        .firstOrNull { relative && context.exists(it) && context.testFiles.isProduction(it) }
}
