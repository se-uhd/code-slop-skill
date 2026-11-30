package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.continues
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.word

/**
 * The exemptions of a test file, as [ExemptionComment] parses them. A comment `code-slop: allow <key> <reason>` covers
 * its own line, or the next statement with its blocks, and `code-slop: allow-file <key> <reason>` covers the file. A
 * statement ends at `;`, at a bracket without a partner, or at a line break that no operator continues. A `;` in the
 * head of an `if` of Go belongs to it, and a statement that ends with `:` in Python covers its indented block.
 * Without [classBodies], a comment above a class or a `describe` block covers only its head.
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

    /** The exemption comments in a wrong place, without a reason, or with an unknown rule key. */
    val invalid = mutableListOf<Finding>()

    init {
        for ((line, found) in exemptionComment.directives(file)) {
            if (found is ExemptionComment.Invalid) invalid += Finding(line, found.message)
            if (found is ExemptionComment.Allow) {
                val lines = if (found.file) 1..file.lines.size else covered(line)
                allowances += Allowance(line, found.rules, lines)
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
        return if (!classBodies && head(tokens, first)) headEnd(tokens, first) else end(tokens, first)
    }

    private fun end(
        tokens: Tokens,
        first: Int
    ): Int {
        val header = tokens.word(first) in HEADERS
        var block = false
        var step = first
        var end = first
        while (!tokens.unpaired(step)) {
            block = block || tokens.isSymbol(step, "{")
            end = tokens.group(step).last
            val semicolon = tokens.isSymbol(end + 1, ";") && header && !block
            step = if (semicolon) end + 2 else end + 1
            if (step >= tokens.size || (!semicolon && tokens.ends(end, step))) break
        }
        val indented = (file.language.syntax as? Syntax.CLike)?.indentedBlocks == true && tokens.isSymbol(end, ":")
        return if (indented) file.indentedEnd(tokens.line(first), tokens.line(end)) else tokens.line(end)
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
        private val HEADERS = setOf("if", "for", "switch", "select")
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

private fun Tokens.ends(
    end: Int,
    next: Int
): Boolean = isSymbol(next, ";") || !continues(end, next)

private val OPENING = setOf("(", "[", "{")

private fun Tokens.unpaired(index: Int): Boolean =
    this[index].kind == Token.Kind.SYMBOL && this[index].text in OPENING && partner(index) < 0
