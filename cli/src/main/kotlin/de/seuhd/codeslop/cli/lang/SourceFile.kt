package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.shell.ShellTree

/**
 * A source file with its comments and the contents of its string literals blanked out in [code], so that a rule
 * matches only code. The quotes stay, and each blanked character keeps its offset, so that offsets in [code] are
 * offsets in [text].
 */
class SourceFile(
    val path: String,
    val language: LanguageAdapter,
    val text: String
) {
    private val lexed = Lexer.lex(text, language.syntax, path)

    val code: String = lexed.code
    val comments: List<Span> = lexed.comments
    val strings: List<Span> = lexed.strings

    /** The literal parts of the templates with interpolations, whose contents are among [strings]. */
    val parts: List<TemplatePart> = lexed.parts

    /** The string literals without an opening quote, such as heredoc bodies, each as a string token of its text. */
    val unquoted: List<Span> = lexed.unquoted
    val lines: List<String> = text.split('\n')
    val codeLines: List<String> = code.split('\n')

    /** The tokens of [code], for the rules that match the structure of the code. */
    val tokens: Tokens by lazy { Tokens(this) }

    /** The names that the imports bind. */
    val imports: Imports by lazy { Imports(tokens) }

    /** The calls, with their names resolved by the imports. */
    val calls: List<Call> by lazy { Call.of(this) }

    /** The loops, each with its header and body. */
    val loops: Loops by lazy { Loops(tokens) }

    /** The named functions with a body, found by the function pattern of the language. */
    val functions: List<DeclaredFunction> by lazy { Functions.of(this) }

    /** The syntax tree of a shell script from shfmt, read once for all rules. */
    val shellTree: ShellTree by lazy { ShellTree.of(this) }

    /**
     * The string literals among [strings] that document the code, such as Python docstrings, in a language whose syntax
     * has them. Each is a statement of its own.
     */
    val documentation: Set<Span> by lazy {
        if ((language.syntax as? Syntax.CLike)?.docstrings == true) tokens.documentation(strings) else emptySet()
    }

    private val lineStarts: IntArray =
        lines.runningFold(0) { start, line -> start + line.length + 1 }.dropLast(1).toIntArray()

    /**
     * The last line of the block that [head] opens by its indentation, as in Python: the lines after [last], the last
     * line of the head, that are indented deeper than [head]. A blank line, a comment line, or a line that continues a
     * text does not end the block.
     */
    fun indentedEnd(
        head: Int,
        last: Int
    ): Int {
        val indent = indentation(codeLines[head - 1])
        return (last + 1..codeLines.size)
            .asSequence()
            .filter { codeLines[it - 1].isNotBlank() }
            .takeWhile { it in continued || indentation(codeLines[it - 1]) > indent }
            .lastOrNull() ?: last
    }

    private val continued: Set<Int> by lazy { strings.flatMap { lineOf(it.start) + 1..lineOf(it.end) }.toSet() }

    private fun indentation(line: String): Int = line.takeWhile { it == ' ' || it == '\t' }.length

    /** The line of [offset], counted from 1. */
    fun lineOf(offset: Int): Int {
        val index = lineStarts.binarySearch(offset)
        return if (index >= 0) index + 1 else -index - 1
    }

    /** The offset of the first character of [line], counted from 1. */
    fun startOf(line: Int): Int = lineStarts[line - 1]

    /** The offset of the bracket that closes the one at [open] in [code], or -1. */
    fun closing(open: Int): Int {
        val close = PAIRS[code.getOrNull(open)]
        var depth = 0
        var i = open
        while (close != null && i < code.length) {
            if (code[i] == code[open]) depth++
            if (code[i] == close) depth--
            if (depth == 0) break
            i++
        }
        return if (close != null && i < code.length) i else -1
    }

    private companion object {
        private val PAIRS = mapOf('(' to ')', '{' to '}', '[' to ']')
    }
}

/** A range of offsets in a source file, such as a comment or the contents of a string literal. */
data class Span(
    val start: Int,
    val end: Int
) {
    val range: IntRange get() = start until end
}
