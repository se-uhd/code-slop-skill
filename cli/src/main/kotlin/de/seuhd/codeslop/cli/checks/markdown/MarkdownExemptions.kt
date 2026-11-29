package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.ExemptionComment

/**
 * The exemption comments of a Markdown file, each in an HTML comment such as
 * `<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` (ADR 005), outside a code span, a code block, and
 * the front matter. A comment covers its own line, or, on a line of its own, the lines up to the next blank line, and
 * `allow-file` covers the whole file.
 */
class MarkdownExemptions(
    private val lines: List<String>,
    exemptionComment: ExemptionComment
) {
    private val allowed = mutableListOf<Pair<Set<String>, IntRange>>()

    /** The index of each line with an exemption comment that exempts nothing, and the message that says why. */
    val invalid = mutableListOf<Pair<Int, String>>()

    init {
        MarkdownLines(lines).text(indented = true).forEach { (index, line) ->
            COMMENT.findAll(line.replace(CODE, " ")).forEach { comment ->
                val directive = exemptionComment.parse(comment.groupValues[1].trim())
                if (directive is ExemptionComment.Allow) {
                    allowed += directive.rules to range(index, directive.file, comment.value)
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

    private fun range(
        index: Int,
        file: Boolean,
        comment: String
    ): IntRange {
        val end = (index + 1 until lines.size).firstOrNull { lines[it].isBlank() } ?: lines.size
        return when {
            file -> lines.indices
            lines[index].trim() == comment.trim() -> index until end
            else -> index..index
        }
    }

    private companion object {
        private val COMMENT = Regex("""<!--(.*?)-->""")
        private val CODE = Regex("`+[^`]*`+")
    }
}
