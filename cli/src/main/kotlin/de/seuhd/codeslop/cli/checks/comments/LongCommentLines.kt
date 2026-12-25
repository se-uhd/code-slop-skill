package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * Finds the lines for `short-comment-lines`: each line with a comment and more than [max] code points, counting the
 * code before the comment and not the line end. A line passes when no edit of its comments can shorten it. A directive
 * and a one-word text, such as a directive that no profile lists, pass even after code, where the tool reads them. A
 * link passes only when no code precedes it. So does the first line of an external reference that [references]
 * finds, if it holds only the link and the first word of the reason.
 */
class LongCommentLines(
    private val max: Int,
    private val references: CommentRules
) {
    /** The findings in the lines of the comment [groups] of [file], except the lines that [exempt] exempts. */
    fun issues(
        file: SourceFile,
        groups: List<CommentGroup>,
        exempt: (Int) -> Boolean
    ): List<Issue> =
        groups
            .flatMap { group ->
                val start = references.externalReferenceStart(group)
                (group.line..group.endLine).filter { shortens(group, it, start) }
            }.distinct()
            .mapNotNull { line ->
                val length = file.lines[line - 1].removeSuffix("\r").let { it.codePointCount(0, it.length) }
                val message = "the comment line has $length characters, more than $max. $FIX"
                Issue(file.path, line, message, suppressible = true, kind = KIND)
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
        val wraps = WORDS.containsMatchIn(text) && !(line == start && references.holdsOnlyLinkAndWord(text))
        val moves = line == group.line && group.trailing && !word
        return !group.directives.getOrElse(index) { false } && (moves || wraps)
    }

    companion object {
        /** The rule ID of the rule. */
        const val RULE = "short-comment-lines"

        private const val KIND = "long-comment-line"
        private const val FIX =
            "Wrap the comment, and move a comment after code to a line of its own ([comments] max-line-length)."

        private val WORDS = Regex("""\S\s+\S""")
        private val LINK = Regex("""https?://""")
    }
}
