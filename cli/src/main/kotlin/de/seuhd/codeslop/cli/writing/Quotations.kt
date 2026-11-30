package de.seuhd.codeslop.cli.writing

/**
 * The quotations of a line in straight, single, or typographic quotes. A quote opens after a space, a bracket, or the
 * start of the line and before a character, and it closes an open quotation of its kind before a space, a mark, or the
 * end. So a quotation can hold another one, and neither the apostrophe of `it's` or `'90s` nor the mark of inches in
 * `12" wide` opens one, while `'...` does. A guillemet opens also before a space, as French writes it, and German
 * closes `„` with `“`.
 */
object Quotations {
    /**
     * [text] with each quotation replaced by [placeholder], which keeps a `.`, `!`, or `?` that ends the quotation. A
     * quotation in typographic quotes keeps its quotes around the placeholder, so that `no-typographic-characters`
     * still finds them.
     */
    fun replace(
        text: String,
        placeholder: String
    ): String {
        val out = StringBuilder()
        var from = 0
        for (span in scan(text, null).spans) {
            val marks = typographic(text[span.first])
            out.append(text, from, span.first)
            if (marks) out.append(text[span.first])
            out.append(placeholder).append(end(text, span.last))
            if (marks) out.append(text[span.last])
            from = span.last + 1
        }
        return out.append(text.substring(from)).toString()
    }

    /** The index of the quote that opens a quotation that [text] leaves open, or -1. */
    fun unclosed(text: String): Int = scan(text, null).open

    /** The index of the quote that closes a quotation that [opener] opened on a line before [text], or -1. */
    fun close(
        text: String,
        opener: Char
    ): Int = KINDS.firstOrNull { it.open == opener }?.let { scan(text, it).close } ?: -1

    /**
     * Whether [quote] is a typographic quote, which the replacement of a quotation keeps for
     * `no-typographic-characters`.
     */
    fun typographic(quote: Char): Boolean = quote != '"' && quote != '\''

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

    private class Kind(
        val open: Char,
        val close: Char
    ) {
        /** Whether the quote opens before [after]: a guillemet also before a space, an apostrophe before a letter. */
        fun opens(after: Char): Boolean =
            (open in GUILLEMETS || !after.isWhitespace()) && (open != '\'' || after.isLetter() || after in ELLIPSIS)
    }

    private class Scan(
        private var kind: Kind?
    ) {
        val spans = mutableListOf<IntRange>()
        var close = -1
            private set
        private var depth = if (kind == null) 0 else 1
        private var start = -1

        val open: Int get() = if (depth > 0) start else -1

        fun quote(
            text: String,
            index: Int
        ) {
            val char = text[index]
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + 1)
            val current = kind
            when {
                current != null && char == current.close && after?.isLetterOrDigit() != true -> {
                    depth--
                    if (depth == 0) {
                        if (start >= 0) spans += start..index else close = index
                        kind = null
                    }
                }

                before?.isLetterOrDigit() != true && after != null -> {
                    val opened = (current?.let { listOf(it) } ?: KINDS).firstOrNull { it.open == char }
                    if (opened != null && opened.opens(after)) {
                        if (depth == 0) start = index
                        kind = opened
                        depth++
                    }
                }
            }
        }
    }

    private fun scan(
        text: String,
        kind: Kind?
    ): Scan {
        val scan = Scan(kind)
        text.forEachIndexed { index, char -> if (char in QUOTES) scan.quote(text, index) }
        return scan
    }

    private const val GUILLEMETS = "\u00ab\u00bb\u2039\u203a"
    private const val ELLIPSIS = ".\u2026"
    private val KINDS =
        listOf(
            Kind('"', '"'),
            Kind('\'', '\''),
            Kind('\u201c', '\u201d'),
            Kind('\u2018', '\u2019'),
            Kind('\u201e', '\u201c'),
            Kind('\u201a', '\u2018'),
            Kind('\u00ab', '\u00bb'),
            Kind('\u00bb', '\u00ab'),
            Kind('\u2039', '\u203a'),
            Kind('\u203a', '\u2039')
        )
    private val QUOTES = KINDS.flatMap { listOf(it.open, it.close) }.toSet()
}
