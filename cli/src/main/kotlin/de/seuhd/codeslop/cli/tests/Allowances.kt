package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The exemptions in a test file, as [ExemptionComment] parses them. A comment `code-slop: allow <key> <reason>` after
 * code covers its line. On a line of its own, it covers the next statement with its blocks, as [TestStatements] reads
 * it. `allow-file` covers the whole file. Without [classBodies], a comment above a class or a `describe` block covers
 * only its head.
 */
class Allowances(
    private val file: SourceFile,
    exemptionComment: ExemptionComment,
    private val classBodies: Boolean = true
) {
    private class Allowance(
        val line: Int,
        val rules: Set<String>,
        val lines: IntRange
    ) {
        val used = mutableSetOf<String>()
    }

    private val allowances = mutableListOf<Allowance>()
    private val statements by lazy { TestStatements(file) }

    /** The exemption comments in a wrong place, without a reason, or with an unknown rule key. */
    val invalid = mutableListOf<Finding>()

    init {
        for ((line, _, found) in exemptionComment.directives(file)) {
            if (found is ExemptionComment.Invalid) invalid += Finding(line, found.message)
            if (found is ExemptionComment.Allow) {
                val lines = if (found.file) 1..file.lines.size else covered(line)
                allowances += Allowance(line, found.rules, lines)
            }
        }
    }

    /** Whether an exemption covers [rule] at [line]. Each exemption that covers it counts as used. */
    fun covers(
        rule: String,
        line: Int
    ): Boolean {
        val covering = allowances.filter { rule in it.rules && line in it.lines }
        covering.forEach { it.used += rule }
        return covering.isNotEmpty()
    }

    /** A finding at each exemption comment that names a rule of [rules] but did not cover a finding of that rule. */
    fun unused(rules: Set<String>): List<Finding> =
        allowances.mapNotNull { allowance ->
            val unused = (allowance.rules intersect rules).minus(allowance.used).sorted()
            val names = unused.joinToString(", ")
            if (unused.isEmpty()) {
                null
            } else {
                Finding(
                    allowance.line,
                    "The exemption comment does not cover a finding of $names."
                )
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
}
