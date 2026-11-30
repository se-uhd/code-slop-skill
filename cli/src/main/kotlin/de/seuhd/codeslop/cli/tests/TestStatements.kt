package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.continues
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.word

/**
 * The statements of a test file, as an exemption comment covers them. A statement ends at `;`, at a bracket without a
 * partner, or at a line break that no operator continues, and it keeps the blocks that it opens. A `;` in the head of
 * an `if` of Go belongs to it, and a statement that ends with `:` in Python keeps its indented block. A class or a
 * group of tests, such as `describe`, is a head whose body holds statements of their own.
 */
class TestStatements(
    private val file: SourceFile
) {
    private val tokens = file.tokens
    private val indentedBlocks = (file.language.syntax as? Syntax.CLike)?.indentedBlocks == true

    /** The last line of the statement that starts at the token [first], with its blocks. */
    fun lastLine(first: Int): Int {
        val head = headEnd(first)
        return if (indented(head)) file.indentedEnd(tokens.line(first), tokens.line(head)) else tokens.line(head)
    }

    /** The index of the last token of the statement that starts at the token [first], with its blocks. */
    fun end(first: Int): Int {
        val head = headEnd(first)
        if (!indented(head)) return head
        val line = file.indentedEnd(tokens.line(first), tokens.line(head))
        val next = if (line < file.lines.size) tokens.indexAt(file.startOf(line + 1)) else tokens.size
        return maxOf(head, next - 1)
    }

    /** Whether the statement that starts at the token [first] opens a class or a group of tests, after annotations. */
    fun head(first: Int): Boolean {
        val index = declaration(first) ?: return false
        val word = tokens.word(index)
        val describe = word == "test" && tokens.isSymbol(index + 1, ".") && tokens.isWord(index + 2, "describe")
        return word in DECLARATIONS || word in BLOCKS || describe
    }

    /** The index of the brace that opens the body of the head at the token [first], or null when it has none. */
    fun body(first: Int): Int? {
        var index = first
        while (index < tokens.size && !tokens.isSymbol(index, "{") && continues(index, first)) {
            val partner = tokens.partner(index)
            index = if (partner > index && !opensBody(index, partner)) partner + 1 else index + 1
        }
        return index.takeIf { tokens.isSymbol(it, "{") }
    }

    /**
     * The tokens of the body of the head at the token [first], up to [last]: inside its braces, or the indented block
     * after its colon in Python. It is null for a head without a body, such as `object A` of Kotlin.
     */
    fun members(
        first: Int,
        last: Int
    ): IntRange? {
        val colon = headEnd(first)
        val open = if (indentedBlocks) null else body(first)?.takeIf { it <= last }
        return when {
            indented(colon) && colon < last -> (colon + 1)..last
            open != null && tokens.partner(open) in (open + 1)..last -> (open + 1) until tokens.partner(open)
            else -> null
        }
    }

    private fun headEnd(first: Int): Int {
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
        return end
    }

    private fun indented(head: Int): Boolean = indentedBlocks && tokens.isSymbol(head, ":")

    private fun declaration(first: Int): Int? {
        var index = first
        while (tokens.isSymbol(index, "@") || tokens.word(index) in MODIFIERS) {
            index =
                when {
                    tokens.isSymbol(index, "@") && tokens.isSymbol(index + 2, "(") -> tokens.partner(index + 2) + 1
                    tokens.isSymbol(index, "@") -> index + 2
                    else -> index + 1
                }
            if (index <= 0) return null
        }
        return index
    }

    private fun continues(
        index: Int,
        first: Int
    ): Boolean {
        val broken = index > first && tokens.line(index) != tokens.line(index - 1)
        return !broken || tokens[index - 1].text in CONTINUED || tokens[index].text in CONTINUING
    }

    private fun opensBody(
        open: Int,
        close: Int
    ): Boolean = (open + 1 until close).any { tokens.isSymbol(it, "{") }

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
