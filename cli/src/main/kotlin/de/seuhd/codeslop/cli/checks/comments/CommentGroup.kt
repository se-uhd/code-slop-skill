package de.seuhd.codeslop.cli.checks.comments

/**
 * Comments that belong together in the terms of the comment rules: one block comment, or line comments of the same
 * kind on consecutive lines.
 *
 * @property lines the text of each line without the comment markers and without the one space after a line marker
 * @property raw the text of the first comment with its markers
 * @property trailing whether code comes before the comment on its first line
 * @property directives whether each of [lines] comes from a directive of a tool
 * @property escapes whether each of [lines] is an escape hatch or a follows marker of code-slop and nothing else, which
 *   the rules leave out without exempting the rest of the group
 */
data class CommentGroup(
    val line: Int,
    val endLine: Int,
    val kind: Kind,
    val lines: List<String>,
    val raw: String,
    val trailing: Boolean,
    val directives: List<Boolean>,
    val escapes: List<Boolean> = lines.map { false }
) {
    /** Whether the first comment is a directive of a tool. */
    val directive: Boolean get() = directives.firstOrNull() == true

    /** The lines that come neither from a directive nor from an escape hatch. */
    val text: List<String> get() = lines.filterIndexed { index, _ -> !directives[index] && !escapes[index] }

    /** The kinds of comment that the rules tell apart. */
    enum class Kind { LINE, BLOCK, DOC, PACKAGE_DOC }

    val isDoc: Boolean get() = kind == Kind.DOC || kind == Kind.PACKAGE_DOC
}
