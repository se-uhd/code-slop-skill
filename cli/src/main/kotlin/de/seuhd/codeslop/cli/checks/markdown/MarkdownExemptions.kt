package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.ExemptionComment

/**
 * The exemption comments of a Markdown file, each in an HTML comment such as
 * `<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` (ADR 005), outside a code span, a code block, and
 * the front matter. A comment covers its own lines, or, when it stands on lines of its own, the lines up to the next
 * blank line. `allow-file` covers the whole file. An exemption comment continues on the next lines of its HTML comment.
 */
class MarkdownExemptions(
    private val lines: List<String>,
    exemptionComment: ExemptionComment
) {
    private val allowed = mutableListOf<Pair<Set<String>, IntRange>>()

    /** The index of each line with an exemption comment that exempts nothing, and the message that gives the reason. */
    val invalid = mutableListOf<Pair<Int, String>>()

    /** The rule keys of the comments `allow-file`, which exempt the whole file. */
    val fileRules = mutableSetOf<String>()

    init {
        for (comment in comments()) {
            for ((first, last, directive) in exemptionComment.read(comment.lines, comment.afterText)) {
                val index = comment.first + first
                if (directive is ExemptionComment.Allow) {
                    allowed += directive.rules to range(index, comment.first + last, directive.file, comment)
                    if (directive.file) fileRules += directive.rules
                }
                if (directive is ExemptionComment.Invalid) invalid += index to directive.message
            }
        }
    }

    /** Whether an exemption comment exempts the line at [index] from [rule]. */
    fun covers(
        rule: String,
        index: Int
    ): Boolean = allowed.any { (rules, range) -> rule in rules && index in range }

    private class Comment(
        val first: Int,
        val lines: List<String>,
        val afterText: Boolean,
        val own: Boolean,
        val end: Int
    )

    private class Open(
        val first: Int,
        val lines: MutableList<String>,
        val afterText: Boolean
    )

    private fun comments(): List<Comment> {
        val found = mutableListOf<Comment>()
        var open: Open? = null
        var previous = -2
        for ((index, text) in MarkdownLines(lines).text(indented = true)) {
            val line = text.replace(CODE, CODE_SPAN)
            if (index != previous + 1) open = null
            previous = index
            var column = 0
            val opened = open
            if (opened != null) {
                val close = line.indexOf(CLOSE)
                if (close < 0) {
                    opened.lines += line.trim()
                    continue
                }
                opened.lines += line.substring(0, close).trim()
                val own = !opened.afterText && line.substring(close + CLOSE.length).isBlank()
                found += Comment(opened.first, opened.lines, opened.afterText, own, index)
                open = null
                column = close + CLOSE.length
            }
            var at = line.indexOf(OPEN, column)
            while (at >= 0) {
                val inner = at + OPEN.length
                val close = line.indexOf(CLOSE, inner)
                val afterText = line.substring(0, at).isNotBlank()
                if (close < 0) {
                    open = Open(index, mutableListOf(line.substring(inner).trim()), afterText)
                    break
                }
                val own = !afterText && line.substring(close + CLOSE.length).isBlank()
                found += Comment(index, listOf(line.substring(inner, close).trim()), afterText, own, index)
                at = line.indexOf(OPEN, close + CLOSE.length)
            }
        }
        return found
    }

    private fun range(
        index: Int,
        last: Int,
        file: Boolean,
        comment: Comment
    ): IntRange {
        val end = (comment.end + 1 until lines.size).firstOrNull { lines[it].isBlank() } ?: lines.size
        return when {
            file -> lines.indices
            comment.own -> index until end
            else -> index..last
        }
    }

    private companion object {
        private const val OPEN = "<!--"
        private const val CLOSE = "-->"
        private const val CODE_SPAN = "\u0000"
        private val CODE = Regex("`+[^`]*`+")
    }
}
