package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The detector of `short-comment-lines`: each line with a comment and more than [max] code points, counted with the
 * code before a comment and without the line end. A line passes when no change of its comments can shorten it. A
 * directive passes also after code, because its tool reads it on that line. Another comment after code can move above
 * the code. Without code before it, a text of one word passes, such as a link. So does the start of a pointer to an
 * external constraint, as [pointers] finds it, that holds only the link and the first word of the reason.
 */
class LongCommentLines(
    private val max: Int,
    private val pointers: CommentRules
) {
    /** The violations of the lines of the comment [groups] of [file], without the lines that [exempt] exempts. */
    fun violations(
        file: SourceFile,
        groups: List<CommentGroup>,
        exempt: (Int) -> Boolean
    ): List<Violation> =
        groups
            .flatMap { group ->
                val start = pointers.externalPointerStart(group)
                (group.line..group.endLine).filter { shortens(group, it, start) }
            }.distinct()
            .mapNotNull { line ->
                val length = file.lines[line - 1].removeSuffix("\r").let { it.codePointCount(0, it.length) }
                Violation(file.path, line, "the line of the comment has $length characters, more than $max. $FIX")
                    .takeIf { length > max && !exempt(line) }
            }

    private fun shortens(
        group: CommentGroup,
        line: Int,
        start: Int?
    ): Boolean {
        val index = group.textLines.indexOf(line)
        val text = group.lines.getOrNull(index).orEmpty()
        val wraps = WORDS.containsMatchIn(text) && !(line == start && LINK_AND_WORD.containsMatchIn(text))
        return !group.directives.getOrElse(index) { false } && ((line == group.line && group.trailing) || wraps)
    }

    companion object {
        /** The key of the rule. */
        const val RULE = "short-comment-lines"

        private const val FIX = "Wrap the comment, and move a comment after code to a line of its own ($RULE)."

        private val WORDS = Regex("""\S\s+\S""")
        private val LINK_AND_WORD = Regex("""https?://\S+\s+\S+\s*$""")
    }
}
