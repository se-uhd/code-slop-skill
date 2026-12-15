package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * Finds the lines for `short-comment-lines`: each line with a comment and more than [max] code points, counting the
 * code before the comment and not the line end. A line passes when no edit of its comments can shorten it. A directive
 * and a one-word text, such as a tool marker that no profile lists, pass even after code, where the tool reads them. A
 * link passes only when no code precedes it. So does the first line of an external pointer that [pointers] finds, if
 * it holds only the link and the first word of the reason.
 */
class LongCommentLines(
    private val max: Int,
    private val pointers: CommentRules
) {
    /** The violations in the lines of the comment [groups] of [file], except the lines that [exempt] exempts. */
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
                Violation(file.path, line, "the comment line has $length characters, more than $max. $FIX")
                    .takeIf { length > max && !exempt(line) }
            }

    private fun shortens(
        group: CommentGroup,
        line: Int,
        start: Int?
    ): Boolean {
        val index = group.textLines.indexOf(line)
        val text = group.lines.getOrNull(index).orEmpty()
        val word = text.isNotBlank() && !WORDS.containsMatchIn(text) && !LINK.containsMatchIn(text)
        val wraps = WORDS.containsMatchIn(text) && !(line == start && pointers.holdsOnlyLinkAndWord(text))
        val moves = line == group.line && group.trailing && !word
        return !group.directives.getOrElse(index) { false } && (moves || wraps)
    }

    companion object {
        /** The key of the rule. */
        const val RULE = "short-comment-lines"

        private const val FIX = "Wrap the comment, and move a comment after code to a line of its own ($RULE)."

        private val WORDS = Regex("""\S\s+\S""")
        private val LINK = Regex("""https?://""")
    }
}
