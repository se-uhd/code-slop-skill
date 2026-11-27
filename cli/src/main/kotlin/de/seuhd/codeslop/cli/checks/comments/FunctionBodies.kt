package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The function bodies of a source file, found in the code that the lexer leaves after each [keyword]. After the
 * keyword come the brackets of the receiver, the type parameters, and the parameters, then the result type up to the
 * brace of the body. A result
 * type holds braces only after a keyword of [typeBraces], such as `struct{}`. A signature that ends at the end of its
 * line, or at a bracket or comma that closes around it, has no body.
 */
class FunctionBodies(
    keyword: String,
    private val typeBraces: Set<String>
) {
    private val start = Regex("""\b${Regex.escape(keyword)}\b""")

    /** The lines of each body, from the line after its opening brace to the line of its closing brace. */
    fun lines(file: SourceFile): List<IntRange> =
        start
            .findAll(file.code)
            .mapNotNull { match ->
                val open = body(file, match.range.last + 1)
                val close = if (open < 0) -1 else file.closing(open)
                if (close < 0) null else (file.lineOf(open) + 1)..file.lineOf(close)
            }.toList()

    /** The offset of the brace of the body of the signature that starts at [from], or -1. */
    private fun body(
        file: SourceFile,
        from: Int
    ): Int {
        val code = file.code
        var i = from
        var open = NONE
        while (open == NONE && i < code.length) {
            val c = code[i]
            when {
                c == '{' -> open = i
                c in ENDS -> open = -1
                c == '(' || c == '[' -> i = after(file, i)
                c.isLetter() || c == '_' -> i = word(file, i)
                else -> i++
            }
        }
        return open
    }

    /** The offset after the bracket that closes the one at [open], or the end of the code. */
    private fun after(
        file: SourceFile,
        open: Int
    ): Int = file.closing(open).let { if (it < 0) file.code.length else it + 1 }

    /** The offset after the word at [at], and after the braces that follow it when it is one of [typeBraces]. */
    private fun word(
        file: SourceFile,
        at: Int
    ): Int {
        val code = file.code
        var end = at
        while (end < code.length && (code[end].isLetterOrDigit() || code[end] == '_')) end++
        var next = end
        while (next < code.length && (code[next] == ' ' || code[next] == '\t')) next++
        val braces = code.substring(at, end) in typeBraces && code.getOrNull(next) == '{'
        return if (braces) after(file, next) else end
    }

    private companion object {
        const val NONE = -2
        const val ENDS = "\n;,)}="
    }
}
