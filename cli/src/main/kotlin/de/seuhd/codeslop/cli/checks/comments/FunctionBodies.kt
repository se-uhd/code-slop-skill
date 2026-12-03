package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The function bodies of a source file, found in the code that the lexer leaves after each match of [start], such as
 * the keyword `func`. After the match come the brackets of the receiver, the type parameters, and the parameters, then
 * the result type up to a bracket of [brackets], such as `{`. A result type holds braces only after a keyword of
 * [typeBraces], such as `struct{}`. A signature that ends at the end of its line, or at a bracket or comma that closes
 * around it, has no body. With [delimiters], such as `:` and `;` of jq, a body opens at the first delimiter and closes
 * at the second outside brackets, after the bodies of the functions that start in it.
 */
class FunctionBodies(
    private val start: Regex,
    private val typeBraces: Set<String>,
    private val delimiters: Pair<Char, Char>? = null,
    private val brackets: Set<Char> = setOf('{')
) {
    /** The lines of each body, from the line after its opening delimiter to the line of its closing delimiter. */
    fun lines(file: SourceFile): List<IntRange> {
        val leads = start.findAll(file.code).associate { it.range.first to it.range.last + 1 }
        return leads.values.mapNotNull { end ->
            body(file, end)?.let { open ->
                val close = if (delimiters == null) file.closing(open) else close(file, open + 1, leads)
                if (close == -1) null else (file.lineOf(open) + 1)..file.lineOf(close)
            }
        }
    }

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
                delimiters?.let { c == it.first } ?: (c in brackets) -> open = i
                c in ENDS -> ended = true
                c == '(' || c == '[' -> i = after(file, i)
                c.isLetter() || c == '_' -> i = word(file, i)
                else -> i++
            }
        }
        return open
    }

    private fun close(
        file: SourceFile,
        from: Int,
        leads: Map<Int, Int>
    ): Int {
        val code = file.code
        val end = delimiters?.second
        var i = from
        var inner = 0
        while (i < code.length && !(code[i] == end && inner == 0)) {
            val lead = leads[i]
            when {
                code[i] in OPENING -> {
                    i = after(file, i)
                }

                code[i] == end -> {
                    inner--
                    i++
                }

                lead != null -> {
                    inner++
                    i = lead
                }

                else -> {
                    i++
                }
            }
        }
        return if (i < code.length) i else -1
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
        const val OPENING = "([{"
    }
}
