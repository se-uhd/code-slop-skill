package de.seuhd.codeslop.cli.writing

/**
 * The quotations in straight double quotes of a line. A quote opens after a space, a bracket, or the start of the
 * line and before a character, and it closes an open quotation before a space, a mark, or the end. So a quotation can
 * hold another one, and the mark of inches in `12" wide` opens none.
 */
object Quotations {
    /** [text] with each quotation replaced by [placeholder], which keeps a `.`, `!`, or `?` that ends the quotation. */
    fun replace(
        text: String,
        placeholder: String
    ): String {
        val out = StringBuilder()
        var from = 0
        for (span in scan(text, 0).spans) {
            out.append(text, from, span.first).append(placeholder).append(end(text, span.last))
            from = span.last + 1
        }
        return out.append(text.substring(from)).toString()
    }

    /** The index of the quote that opens a quotation that [text] leaves open, or -1. */
    fun unclosed(text: String): Int = scan(text, 0).open

    /** The index of the quote that closes a quotation that a line before [text] opened, or -1. */
    fun close(text: String): Int = scan(text, 1).close

    /** The mark that ends the quotation whose closing quote is at [close], as in `"the file is empty."`. */
    fun end(
        text: String,
        close: Int
    ): String =
        text
            .getOrNull(close - 1)
            ?.takeIf { it in ".!?" }
            ?.toString()
            .orEmpty()

    private class Scan(
        initial: Int
    ) {
        val spans = mutableListOf<IntRange>()
        var close = -1
            private set
        private var depth = initial
        private var start = -1

        val open: Int get() = if (depth > 0) start else -1

        fun quote(
            text: String,
            index: Int
        ) {
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + 1)
            if (depth > 0 && after?.isLetterOrDigit() != true) {
                depth--
                if (depth == 0 && start >= 0) spans += start..index
                if (depth == 0 && start < 0) close = index
            } else if (before?.isLetterOrDigit() != true && after?.isWhitespace() == false) {
                if (depth == 0) start = index
                depth++
            }
        }
    }

    private fun scan(
        text: String,
        initial: Int
    ): Scan {
        val scan = Scan(initial)
        text.forEachIndexed { index, char -> if (char == '"') scan.quote(text, index) }
        return scan
    }
}
