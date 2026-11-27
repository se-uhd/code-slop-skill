package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The escape hatches of a test file: a comment `code-slop: allow <ID>[,<ID>...] <reason>` covers its own line, or the
 * next statement and the block that the statement opens, and `code-slop: allow-file <ID> <reason>` covers the file.
 */
class Allowances(
    private val file: SourceFile,
    knownRules: Set<String>
) {
    private data class Allowance(
        val rules: Set<String>,
        val lines: IntRange
    )

    private val allowances = mutableListOf<Allowance>()

    /** The escape hatches without a reason or with an unknown rule ID. */
    val invalid = mutableListOf<Hit>()

    init {
        for (span in file.comments) {
            val comment = file.text.substring(span.range)
            val match = DIRECTIVE.find(comment) ?: continue
            val line = file.lineOf(span.start + match.range.first)
            val rules =
                match.groupValues[2]
                    .split(',')
                    .map { it.trim() }
                    .toSet()
            val reason =
                match.groupValues[3]
                    .substringBefore('\n')
                    .removeSuffix("*/")
                    .trim()
            val unknown = rules - knownRules
            when {
                unknown.isNotEmpty() -> {
                    invalid += Hit(line, "The escape hatch names an unknown rule: $unknown.")
                }

                Regex("[A-Za-z]{2,}").findAll(reason).count() < MIN_REASON_WORDS -> {
                    invalid += Hit(line, "The escape hatch needs a reason: code-slop: allow <ID> <reason>.")
                }

                match.groupValues[1].isNotEmpty() -> {
                    allowances += Allowance(rules, 1..file.lines.size)
                }

                else -> {
                    allowances += Allowance(rules, covered(line))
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

    private companion object {
        private val DIRECTIVE =
            Regex("""code-slop:\s*allow(-file)?\s+([A-Za-z]+\d+[a-z]?(?:\s*,\s*[A-Za-z]+\d+[a-z]?)*)(.*)""")
        const val MIN_REASON_WORDS = 2
    }
}
