package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The function bodies of a source file, found in the code that the lexer leaves after each match of [start], such as
 * the keyword `func`. After the match come the brackets of the receiver, the type parameters, and the parameters, then
 * the result type up to the brace of the body. A result type holds braces only after a keyword of [typeBraces], such as
 * `struct{}`. A signature that ends at the end of its line, or at a bracket or comma that closes around it, has no
 * body.
 */
class FunctionBodies(
    private val start: Regex,
    private val typeBraces: Set<String>
) {
    /** The lines of each body, from the line after its opening brace to the line of its closing brace. */
    fun lines(file: SourceFile): List<IntRange> =
        start
            .findAll(file.code)
            .mapNotNull { match ->
                body(file, match.range.last + 1)?.let { open ->
                    val close = file.closing(open)
                    if (close == -1) null else (file.lineOf(open) + 1)..file.lineOf(close)
                }
            }.toList()

    private fun body(
        file: SourceFile,
        from: Int
    ): Int? {
        val code = file.code
        var i = from
        var open: Int? = null
        var ended = false
        while (open == null && !ended && i < code.length) {
            val c = code[i]
            when {
                c == '{' -> open = i
                c in ENDS -> ended = true
                c == '(' || c == '[' -> i = after(file, i)
                c.isLetter() || c == '_' -> i = word(file, i)
                else -> i++
            }
        }
        return open
    }

    private fun after(
        file: SourceFile,
        open: Int
    ): Int = file.closing(open).let { close -> if (close == -1) file.code.length else close + 1 }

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
        const val ENDS = "\n;,)}="
    }
}
