package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.word

/**
 * The exemptions of a test file, as [ExemptionComment] parses them for every check. A comment `code-slop: allow
 * <ID>[,<ID>...] <reason>` covers its own line, or the next statement and the block that the statement opens, and
 * `code-slop: allow-file <ID> <reason>` covers the file. A statement ends at the bracket that pairs with its first
 * bracket. Without [classBodies], a comment above a class or a `describe` block covers only its head.
 */
class Allowances(
    private val file: SourceFile,
    exemptionComment: ExemptionComment,
    private val classBodies: Boolean = true
) {
    private class Allowance(
        val line: Int,
        val rules: Set<String>,
        val lines: IntRange
    ) {
        val used = mutableSetOf<String>()
    }

    private val allowances = mutableListOf<Allowance>()

    /** The exemption comments in a wrong place, without a reason, or with an unknown rule ID. */
    val invalid = mutableListOf<Finding>()

    init {
        for (span in file.comments) {
            for ((index, found) in exemptionComment.find(file.text.substring(span.range))) {
                val line = file.lineOf(span.start) + index
                if (found is ExemptionComment.Invalid) invalid += Finding(line, found.message)
                if (found is ExemptionComment.Allow) {
                    val lines = if (found.file) 1..file.lines.size else covered(line)
                    allowances += Allowance(line, found.rules, lines)
                }
            }
        }
    }

    /** Whether an exemption covers [rule] at [line]. Each exemption that covers it counts as used. */
    fun covers(
        rule: String,
        line: Int
    ): Boolean {
        val covering = allowances.filter { rule in it.rules && line in it.lines }
        covering.forEach { it.used += rule }
        return covering.isNotEmpty()
    }

    /** Each exemption comment with rules of [rules] that covered no finding, at the line of the comment. */
    fun unused(rules: Set<String>): List<Finding> =
        allowances.mapNotNull { allowance ->
            val unused = (allowance.rules intersect rules).minus(allowance.used).sorted()
            val names = unused.joinToString(", ")
            if (unused.isEmpty()) {
                null
            } else {
                Finding(
                    allowance.line,
                    "The exemption comment covers no finding of $names."
                )
            }
        }

    private fun covered(line: Int): IntRange {
        var next = line + 1
        while (next <= file.lines.size && skippable(file.codeLines[next - 1])) next++
        return if (file.codeLines[line - 1].isNotBlank() ||
            next > file.lines.size
        ) {
            line..line
        } else {
            line..statement(next)
        }
    }

    private fun statement(next: Int): Int {
        val tokens = file.tokens
        val first = tokens.indexAt(file.startOf(next))
        if (first >= tokens.size || tokens.line(first) != next) return next
        val head = !classBodies && head(tokens, first)
        val open =
            (first until tokens.size)
                .takeWhile { tokens.line(it) == next }
                .firstOrNull { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in OPENING }
        val close = open?.let { tokens.partner(it) }?.takeIf { it > open }
        return when {
            head -> headEnd(tokens, first)
            close == null -> next
            tokens.isSymbol(open, "{") -> tokens.line(close)
            else -> block(tokens, close)
        }
    }

    private fun block(
        tokens: Tokens,
        close: Int
    ): Int {
        val line = tokens.line(close)
        val brace =
            (close + 1 until tokens.size)
                .takeWhile { tokens.line(it) == line }
                .firstOrNull { tokens.isSymbol(it, "{") }
        val end = brace?.let { tokens.partner(it) }?.takeIf { it > brace }
        return if (end == null) line else tokens.line(end)
    }

    private fun head(
        tokens: Tokens,
        first: Int
    ): Boolean {
        var index = first
        while (tokens.isSymbol(index, "@") || tokens.word(index) in MODIFIERS) {
            index =
                when {
                    tokens.isSymbol(index, "@") && tokens.isSymbol(index + 2, "(") -> tokens.partner(index + 2) + 1
                    tokens.isSymbol(index, "@") -> index + 2
                    else -> index + 1
                }
            if (index <= 0) return false
        }
        val word = tokens.word(index)
        val describe = word == "test" && tokens.isSymbol(index + 1, ".") && tokens.isWord(index + 2, "describe")
        return word in DECLARATIONS || word in BLOCKS || describe
    }

    private fun headEnd(
        tokens: Tokens,
        first: Int
    ): Int {
        var index = first
        while (index < tokens.size && !tokens.isSymbol(index, "{") && continues(tokens, index, first)) {
            val partner = tokens.partner(index)
            val skips = tokens.isSymbol(index, "(") || tokens.isSymbol(index, "[") || tokens.isSymbol(index, "<")
            index = if (skips && partner > index && !opensBody(tokens, index, partner)) partner + 1 else index + 1
        }
        return if (tokens.isSymbol(index, "{")) tokens.line(index) else tokens.line(first)
    }

    private fun continues(
        tokens: Tokens,
        index: Int,
        first: Int
    ): Boolean {
        val broken = index > first && tokens.line(index) != tokens.line(index - 1)
        return !broken || tokens[index - 1].text in CONTINUED || tokens[index].text in CONTINUING
    }

    private fun opensBody(
        tokens: Tokens,
        open: Int,
        close: Int
    ): Boolean = (open + 1 until close).any { tokens.isSymbol(it, "{") }

    private fun skippable(code: String): Boolean {
        val trimmed = code.trim()
        return trimmed.isEmpty() || (trimmed.startsWith("@") && '{' !in trimmed)
    }

    private companion object {
        private val CONTINUED = setOf(":", ",", "(", "<", "where", "by", "=")
        private val CONTINUING = setOf(":", ",", "{", "where", ")", ">", ".")
        private val OPENING = setOf("(", "[", "{")
        private val DECLARATIONS = setOf("class", "object", "interface", "struct", "enum", "extension", "protocol")
        private val BLOCKS = setOf("describe", "context", "suite", "fdescribe", "xdescribe")
        private val MODIFIERS =
            setOf(
                "public",
                "internal",
                "private",
                "protected",
                "open",
                "abstract",
                "final",
                "sealed",
                "data",
                "inner",
                "annotation",
                "value",
                "companion",
                "export",
                "default",
                "declare",
                "static",
                "fileprivate"
            )
    }
}
