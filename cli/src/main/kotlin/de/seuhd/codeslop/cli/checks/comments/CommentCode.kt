package de.seuhd.codeslop.cli.checks.comments

/**
 * The lines of a comment that hold code instead of prose. Code is a fenced block, a line indented by a tab, and a block
 * indented by four spaces more than the text after a blank line, as in Markdown. A commented-out declaration is code
 * too, with the lines that continue it at a deeper indentation.
 */
object CommentCode {
    /** Whether each of [lines] is code, given the whitespace before its text in [indents]. */
    fun lines(
        lines: List<String>,
        indents: List<String>
    ): List<Boolean> {
        val base = lines.indices.filter { lines[it].isNotBlank() }.minOfOrNull { indents[it].length } ?: 0
        val state = State(base)
        return lines.indices.map { index -> state.next(lines[index].trim(), indents[index]) }
    }

    private class State(
        private val base: Int
    ) {
        private var fence = false
        private var block = false
        private var blank = true
        private var statement: Int? = null

        fun next(
            text: String,
            indent: String
        ): Boolean {
            val deep = indent.length >= base + BLOCK_INDENT
            val code =
                when {
                    FENCE.containsMatchIn(text) -> true.also { fence = !fence }
                    fence -> true
                    text.isEmpty() -> block
                    else -> code(text, indent, deep)
                }
            if (text.isNotEmpty()) {
                block = code && !fence && deep
                if (!code) statement = null
            }
            blank = text.isEmpty()
            return code
        }

        private fun code(
            text: String,
            indent: String,
            deep: Boolean
        ): Boolean =
            when {
                '\t' in indent || (deep && (blank || block)) -> true
                STATEMENT.containsMatchIn(text) -> true.also { statement = indent.length }
                else -> statement?.let { indent.length > it } == true
            }
    }

    private const val BLOCK_INDENT = 4
    private val FENCE = Regex("""^(?:```|~~~)""")
    private val STATEMENT =
        Regex("""^(?:(?:val|var|let|const)\s+\w+\s*[:=]|(?:fun|func|def|function)\s+\w+\s*\(|[{}]$|.*\s\{$)""")
}
