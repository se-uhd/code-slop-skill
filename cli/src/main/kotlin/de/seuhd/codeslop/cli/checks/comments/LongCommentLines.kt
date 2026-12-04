package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The detector of `short-comment-lines`: the lines of a comment group with more than [max] characters, counted as code
 * points of the whole line of the file, with the code before a comment. A line passes when no wrap can shorten it: a
 * directive, and a comment text of one word, such as a link. So does the start of a pointer to an external constraint,
 * which holds [externalPrefix], the link, and the first word of the reason on one line.
 */
class LongCommentLines(
    private val max: Int,
    externalPrefix: String
) {
    private val external = Regex("""^\s*""" + Regex.escape(externalPrefix) + """https?://\S+\s+\S+\s*$""")

    /** The violations of the lines of [group] in [file], without the lines that [exempt] exempts. */
    fun violations(
        file: SourceFile,
        group: CommentGroup,
        exempt: (Int) -> Boolean
    ): List<Violation> =
        (group.line..group.endLine).mapNotNull { line ->
            val index = line - group.textLine
            val length = file.lines[line - 1].let { it.codePointCount(0, it.length) }
            val text = group.lines.getOrNull(index).orEmpty()
            val wraps = WORDS.containsMatchIn(text) && !external.containsMatchIn(text) && !group.directives[index]
            Violation(file.path, line, "the line of the comment has $length characters, more than $max. $FIX")
                .takeIf { length > max && wraps && !exempt(line) }
        }

    companion object {
        /** The key of the rule. */
        const val RULE = "short-comment-lines"

        private const val FIX = "Wrap the comment, and move a comment after code to a line of its own ($RULE)."

        private val WORDS = Regex("""\S\s+\S""")
    }
}
