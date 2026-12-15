package de.seuhd.codeslop.cli.checks.comments

/**
 * A group of comments that the comment rules treat as one: a block comment, or line comments of the same kind on
 * consecutive lines.
 *
 * @property lines the text of each line without the comment markers and without the one space after a line marker
 * @property trailing whether code comes before the comment on its first line
 * @property directives whether each of [lines] comes from a directive of a tool
 * @property exemptions whether each of [lines] belongs to an exemption comment or a follows marker of code-slop
 * @property textLines the file line of each of [lines]
 * @property indents the whitespace before the text of each of [lines], after the marker or the star of a block comment
 * @property license whether the group is a license notice, as [LicenseNotice] finds it
 */
data class CommentGroup(
    val line: Int,
    val endLine: Int,
    val kind: Kind,
    val lines: List<String>,
    val trailing: Boolean,
    val directives: List<Boolean>,
    val exemptions: List<Boolean> = lines.map { false },
    val textLines: List<Int> = lines.indices.map { line + it },
    val indents: List<String> = lines.map { " " },
    val license: Boolean = false
) {
    /** The line of the first of [lines], after the opening line of a block comment without text. */
    val textLine: Int get() = textLines.firstOrNull() ?: line

    /** Whether the first comment is a directive of a tool. */
    val directive: Boolean get() = directives.firstOrNull() == true

    /** Whether each of [lines] is code, such as a code block of a doc comment or a commented-out statement. */
    val code: List<Boolean> by lazy { CommentCode.lines(lines, indents) }

    /** The lines that come neither from a directive of a tool nor from an exemption comment. */
    val text: List<String> get() = lines.filterIndexed { index, _ -> !directives[index] && !exemptions[index] }

    /** The kinds of comment that the rules distinguish. */
    enum class Kind { LINE, BLOCK, DOC, PACKAGE_DOC }

    val isDoc: Boolean get() = kind == Kind.DOC || kind == Kind.PACKAGE_DOC
}
