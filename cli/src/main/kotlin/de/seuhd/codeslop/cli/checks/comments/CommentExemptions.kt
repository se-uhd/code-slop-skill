package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The lines of comment text that an exemption comment covers in `check-comments`. It covers its own line after code,
 * or the rest of its comment. As the end of its comment, it covers the comment or the declaration right below it
 * without its body. An exemption comment can also be a comment of a program in the file, such as an awk program.
 * `allow-file` covers the file. Unlike an exemption of the test scanner, it never covers the comments inside a block.
 */
class CommentExemptions(
    private val file: SourceFile,
    private val groups: List<CommentGroup>,
    exemptionComment: ExemptionComment
) {
    private val allowed = mutableListOf<Pair<Set<String>, IntRange>>()

    init {
        val directives = (listOf(file) + file.programs).flatMap { exemptionComment.directives(it) }
        for ((line, last, found) in directives) {
            if (found is ExemptionComment.Allow) {
                allowed += found.rules to if (found.file) 1..file.lines.size else covered(line, last)
            }
        }
    }

    /** Whether an exemption comment exempts the comment text at [line] from [rule]. */
    fun covers(
        rule: String,
        line: Int
    ): Boolean = allowed.any { (rules, lines) -> rule in rules && line in lines }

    private fun covered(
        line: Int,
        last: Int
    ): IntRange {
        val group = groups.firstOrNull { line in it.line..it.endLine }
        return when {
            file.codeLines[line - 1].isNotBlank() || group == null -> line..line
            last < group.endLine -> line..group.endLine
            else -> line..below(group.endLine)
        }
    }

    private fun below(end: Int): Int {
        var next = end + 1
        while (next <= file.lines.size && skippable(next)) next++
        val comment = groups.firstOrNull { it.line == next && !it.trailing }
        return when {
            next > file.lines.size -> end
            comment != null -> comment.endLine
            else -> declaration(next)
        }
    }

    private fun declaration(first: Int): Int {
        var last = first
        var parentheses = balance(last)
        while (parentheses > 0 && last < file.lines.size) parentheses += balance(++last)
        return last
    }

    private fun skippable(line: Int): Boolean {
        val code = file.codeLines[line - 1].trim()
        val comment = groups.any { line in it.line..it.endLine }
        return !comment && (code.isEmpty() || (code.startsWith("@") && '{' !in code))
    }

    private fun balance(line: Int): Int =
        file.codeLines[line - 1].let { code ->
            code.count { it == '(' } -
                code.count { it == ')' }
        }
}
