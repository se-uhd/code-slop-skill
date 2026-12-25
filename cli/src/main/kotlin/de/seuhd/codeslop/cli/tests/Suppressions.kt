package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The suppression comments in a test file, as [SuppressionComment] parses them. A comment
 * `code-slop: allow <rule ID> <reason>` after code covers its line. On a line of its own, it covers the next statement
 * with its blocks, as [TestStatements] reads it. `allow-file` covers the whole file. Without [classBodies], a comment
 * above a class or a `describe` block covers only its head.
 */
class Suppressions(
    private val file: SourceFile,
    suppressionComment: SuppressionComment,
    private val classBodies: Boolean = true
) {
    private class Suppression(
        val line: Int,
        val rules: Set<String>,
        val lines: IntRange
    ) {
        val used = mutableSetOf<String>()
    }

    /** A suppression comment at [line] that is not valid or that covers no finding, with the [kind] of its row. */
    data class Problem(
        val line: Int,
        val kind: String,
        val message: String
    )

    private val suppressions = mutableListOf<Suppression>()
    private val statements by lazy { TestStatements(file) }

    /** The suppression comments in a wrong place, without a reason, or with an unknown rule ID. */
    val invalid = mutableListOf<Problem>()

    init {
        for ([line, _, found] in suppressionComment.directives(file)) {
            if (found is SuppressionComment.Invalid) invalid += Problem(line, found.kind, found.message)
            if (found is SuppressionComment.Allow) {
                val lines = if (found.file) 1..file.lines.size else covered(line)
                suppressions += Suppression(line, found.rules, lines)
            }
        }
    }

    /** Whether a suppression comment covers [rule] at [line]. Each comment that covers it counts as used. */
    fun covers(
        rule: String,
        line: Int
    ): Boolean {
        val covering = suppressions.filter { rule in it.rules && line in it.lines }
        covering.forEach { it.used += rule }
        return covering.isNotEmpty()
    }

    /** A finding at each suppression comment that names a rule of [rules] but did not cover a finding of that rule. */
    fun unused(rules: Set<String>): List<Problem> =
        suppressions.mapNotNull { suppression ->
            val unused = (suppression.rules intersect rules).minus(suppression.used).sorted()
            val names = unused.joinToString(", ")
            if (unused.isEmpty()) {
                null
            } else {
                Problem(suppression.line, UNUSED, "The suppression comment does not cover a finding of $names.")
            }
        }

    private fun covered(line: Int): IntRange {
        var next = line + 1
        while (next <= file.lines.size && skippable(file.codeLines[next - 1])) next++
        return if (file.codeLines[line - 1].isNotBlank() ||
            next > file.lines.size
        ) {
            line..line
        } else {
            line..statement(next)
        }
    }

    private fun skippable(code: String): Boolean {
        val trimmed = code.trim()
        return trimmed.isEmpty() || (trimmed.startsWith("@") && '{' !in trimmed)
    }

    private fun statement(next: Int): Int {
        val tokens = file.tokens
        val first = tokens.indexAt(file.startOf(next))
        if (first >= tokens.size || tokens.line(first) != next) return next
        return if (classBodies || !statements.head(first)) {
            statements.lastLine(first)
        } else {
            statements.body(first)?.let(tokens::line) ?: tokens.line(first)
        }
    }

    private companion object {
        const val UNUSED = "unused-suppression-comment"
    }
}
