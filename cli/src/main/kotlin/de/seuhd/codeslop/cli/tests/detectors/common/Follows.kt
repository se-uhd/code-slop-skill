package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.security.MessageDigest

/**
 * `tests-copied-production-function`: a test-side copy of a production function has a comment
 * `code-slop: follows <path>#<name> sha256:<hash>`. The detector reports the comment when the function changed since
 * someone reviewed the copy, or when the path, the function, or the hash is invalid. A function body ends at its
 * closing brace, or with its indented block in a language such as Python.
 */
class FollowedFunctionChanged : Detector {
    override val rule = "tests-copied-production-function"
    override val profile = Detector.ANY

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Follows.references(file).mapNotNull { reference ->
            val refused = Follows.refusal(context, reference.path)
            val current = Follows.hash(context, reference.path, reference.symbol)
            val message =
                when {
                    refused != null -> {
                        refused
                    }

                    current == null -> {
                        "The function ${reference.symbol} is not in ${reference.path}."
                    }

                    reference.hash == null -> {
                        "Record the hash of ${reference.symbol} with scan-tests --update-follows."
                    }

                    !Follows.HASH.matches(reference.hash) -> {
                        "The hash of ${reference.symbol} needs 12 hexadecimal digits, as scan-tests --update-follows " +
                            "writes it."
                    }

                    current != reference.hash -> {
                        "${reference.symbol} in ${reference.path} changed since the copy was reviewed. Review the " +
                            "copy, then run scan-tests --update-follows."
                    }

                    else -> {
                        null
                    }
                }
            message?.let { Finding(reference.line, it) }
        }
}

/** Parses the `code-slop: follows` comments of test-side copies and hashes the production functions that they name. */
object Follows {
    private const val HASH_LENGTH = 12
    private const val HEX = "%02x"
    private val reference =
        Regex(
            """code-slop:\s*follows\s+(?<path>\S+?)#(?:"(?<quoted>[^"]+)"|(?<bare>\S+?))""" +
                """(?:\s+sha256:(?<hash>\S+))?(?=\s|$)"""
        )

    /** The form of a hash: the first 12 hexadecimal digits of the SHA-256 of the function. */
    val HASH = Regex("[0-9a-f]{$HASH_LENGTH}")

    data class Reference(
        val line: Int,
        val path: String,
        val symbol: String,
        val hash: String?,
        val range: IntRange
    )

    fun references(file: SourceFile): List<Reference> =
        file.comments.flatMap { span ->
            reference
                .findAll(file.text.substring(span.range))
                .map {
                    val range = (span.start + it.range.first)..(span.start + it.range.last)
                    val symbol = it.groups["quoted"]?.value ?: it.groups["bare"]?.value.orEmpty()
                    val path = it.groups["path"]?.value.orEmpty()
                    Reference(file.lineOf(span.start), path, symbol, it.groups["hash"]?.value, range)
                }.toList()
        }

    /** Why [path] is not a file in the repository, such as a `..` segment or a link that leads out of it, or null. */
    fun refusal(
        context: ScanContext,
        path: String
    ): String? =
        runCatching {
            RepositoryPaths.resolve(context.root, path, "code-slop: follows")
        }.exceptionOrNull()?.message

    /** The first 12 hexadecimal digits of the SHA-256 of the function [symbol] in [path], or null. */
    fun hash(
        context: ScanContext,
        path: String,
        symbol: String
    ): String? {
        val text = if (refusal(context, path) == null) context.read(path) else null
        val language = Languages.of(path) { text }
        val source = if (text != null && language != null) SourceFile(path, language, text) else null
        return source?.let { body(it, symbol) }?.let { body ->
            val normalized = body.lines().joinToString("\n") { it.trimEnd() }
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            digest.joinToString("") { HEX.format(it) }.take(HASH_LENGTH)
        }
    }

    private fun body(
        source: SourceFile,
        symbol: String
    ): String? {
        val tokens = source.tokens
        val indented = (source.language.syntax as? Syntax.CLike)?.indentedBlocks == true
        return declaration(symbol).find(source.code)?.let { declaration ->
            val line = source.lineOf(declaration.range.first)
            val after = tokens.indexAt(declaration.range.last + 1)
            if (indented) return@let after.takeIf { it < tokens.size }?.let { indentedBody(source, line, it) }
            val open = tokens.forward(after).firstOrNull { tokens.isSymbol(it, "{") || isExpressionBody(tokens, it) }
            val last =
                when {
                    open == null -> null
                    tokens.isSymbol(open, "{") -> tokens.pair(open)?.last
                    else -> expressionEnd(source, open, line)
                }
            last?.let { source.text.substring(source.startOf(line), tokens[it].end) }
        }
    }

    private fun indentedBody(
        source: SourceFile,
        line: Int,
        after: Int
    ): String? {
        val tokens = source.tokens
        val head = tokens.statementEnd(after)
        val last = source.indentedEnd(line, tokens.line(head))
        val end = source.startOf(last) + source.lines[last - 1].length
        return source.text.substring(source.startOf(line), end).takeIf { tokens.isSymbol(head, ":") }
    }

    private fun isExpressionBody(
        tokens: Tokens,
        index: Int
    ): Boolean = tokens.isSymbol(index, "=") || tokens.isSymbol(index, "=>")

    private fun expressionEnd(
        source: SourceFile,
        from: Int,
        line: Int
    ): Int {
        val tokens = source.tokens
        val indent =
            source.text
                .substring(source.startOf(line))
                .takeWhile { it == ' ' || it == '\t' }
                .length
        val last =
            tokens
                .forward(from)
                .takeWhile { tokens.line(it) == line || tokens[it].start - source.startOf(tokens.line(it)) > indent }
                .last()
        return tokens.group(last).last
    }

    private fun declaration(symbol: String): Regex {
        val keyword = """(?:fun|func|function|def)\s+(?:\([^)]*\)\s*)?"""
        return if ('(' in symbol) {
            Regex(keyword + Regex.escape(symbol))
        } else {
            Regex(
                """$keyword${Regex.escape(
                    symbol
                )}\b|\b${Regex.escape(symbol)}\s*[:=]\s*(?:async\s*)?(?:function\b|\()"""
            )
        }
    }
}
