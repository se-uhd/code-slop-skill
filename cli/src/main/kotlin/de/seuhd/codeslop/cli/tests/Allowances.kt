package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The exemptions of a test file, as [ExemptionComment] parses them for every check. A comment `code-slop: allow
 * <ID>[,<ID>...] <reason>` covers its own line, or the next statement and the block that the statement opens, and
 * `code-slop: allow-file <ID> <reason>` covers the file.
 */
class Allowances(
    private val file: SourceFile,
    exemptionComment: ExemptionComment
) {
    private data class Allowance(
        val rules: Set<String>,
        val lines: IntRange
    )

    private val allowances = mutableListOf<Allowance>()

    /** The exemption comments in a wrong place, without a reason, or with an unknown rule ID. */
    val invalid = mutableListOf<Finding>()

    init {
        for (span in file.comments) {
            for ((index, found) in exemptionComment.find(file.text.substring(span.range))) {
                val line = file.lineOf(span.start) + index
                if (found is ExemptionComment.Invalid) invalid += Finding(line, found.message)
                if (found is ExemptionComment.Allow) {
                    allowances += Allowance(found.rules, if (found.file) 1..file.lines.size else covered(line))
                }
            }
        }
    }

    fun covers(
        rule: String,
        line: Int
    ): Boolean = allowances.any { rule in it.rules && line in it.lines }

    private fun covered(line: Int): IntRange {
        var next = line + 1
        while (next <= file.lines.size && skippable(file.codeLines[next - 1])) next++
        return if (file.codeLines[line - 1].isNotBlank() ||
            next > file.lines.size
        ) {
            line..line
        } else {
            statement(line, next)
        }
    }

    private fun statement(
        line: Int,
        next: Int
    ): IntRange {
        var end = next
        var parentheses = balance(file.codeLines[end - 1])
        while (parentheses > 0 && end < file.lines.size) parentheses += balance(file.codeLines[end++])
        val open = file.codeLines[end - 1].indexOf('{')
        val close = if (open < 0) -1 else file.closing(file.startOf(end) + open)
        return line..(if (close < 0) end else file.lineOf(close))
    }

    private fun skippable(code: String): Boolean {
        val trimmed = code.trim()
        return trimmed.isEmpty() || (trimmed.startsWith("@") && '{' !in trimmed)
    }

    private fun balance(code: String): Int = code.count { it == '(' } - code.count { it == ')' }
}
