package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The detector of `short-comment-lines`: each line with a comment and more than [max] code points, counted with the
 * code before a comment and without the line end. A line passes when no change of its comments can shorten it. A
 * directive and a text of one word, such as a marker of a tool that no profile lists, pass also after code, where the
 * tool reads them. A link and the start of a pointer to an external constraint, as [pointers] finds it, with only the
 * link and the first word of the reason, pass only without code before them.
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
