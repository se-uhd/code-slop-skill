package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.statementBefore
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.Severity

/**
 * `uncontrolled-clock-or-locale`: each read of the clock that [pattern] matches, except a read whose value only limits
 * a polling loop. Such a read stands in the condition of the loop or of a branch inside it. It can also set a local
 * variable, such as a deadline, that only such conditions read after the assignment. The time then decides how long
 * the test waits, not what it asserts.
 */
abstract class ClockDetector(
    profile: String,
    pattern: String,
    message: String
) : PatternDetector("uncontrolled-clock-or-locale", profile, pattern, message, Severity.CANDIDATE) {
    override fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean = !Deadlines.limits(file, match.range.first)
}

internal object Deadlines {
    private val CONDITIONS = arrayOf("if", "elif", "while", "until", "for")
    private val DECLARATIONS =
        arrayOf("const", "let", "var", "val", "local", "readonly", "declare", "export", "typeset")
    private val ASSIGNMENTS = setOf("=", ":=")
    private val TARGET_ENDS = ASSIGNMENTS + ":"

    /** Whether the read of a clock at [offset] in [file] only limits a polling loop, as [ClockDetector] describes. */
    fun limits(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val index = at(file.tokens, offset)
        return limit(file, index) || deadline(file, index)
    }

    private fun limit(
        file: SourceFile,
        index: Int
    ): Boolean = file.loops.polling(file.tokens[index].start) && condition(file.tokens, index)

    private fun condition(
        tokens: Tokens,
        index: Int
    ): Boolean {
        val keyword = tokens.statementBefore(index).firstOrNull { tokens.isWord(it, *CONDITIONS) } ?: return false
        val header = keyword + 1
        return tokens.pair(header) == null || header in tokens.enclosings(index)
    }

    private fun deadline(
        file: SourceFile,
        index: Int
    ): Boolean {
        val tokens = file.tokens
        val statement = tokens.statementBefore(index).toList().asReversed()
        val name = statement.firstOrNull { !tokens.isWord(it, *DECLARATIONS) }?.takeIf { tokens.word(it) != null }
        val assigned =
            name != null && symbol(tokens, name + 1, TARGET_ENDS) && statement.any { symbol(tokens, it, ASSIGNMENTS) }
        val uses = name?.takeIf { assigned }?.let { reads(file, statement.first(), tokens[it].text) }.orEmpty()
        return uses.isNotEmpty() && uses.all { limit(file, at(tokens, it)) }
    }

    private fun reads(
        file: SourceFile,
        start: Int,
        name: String
    ): List<Int> {
        val tokens = file.tokens
        val end = tokens.statementEnd(start)
        val brace = tokens.enclosings(start).firstOrNull { tokens.isSymbol(it, "{") }
        val block = brace?.let(tokens::pair)?.last
        val next = tokens.firstAfter(end) { tokens.isWord(it, name) && symbol(tokens, it + 1, ASSIGNMENTS) }
        val stop = listOfNotNull(next, block).minOrNull()
        val scope = tokens[end].end until (stop?.let { tokens[it].start } ?: file.text.length)
        return LocalValues.uses(file, name).filter(scope::contains)
    }

    private fun symbol(
        tokens: Tokens,
        index: Int,
        symbols: Set<String>
    ): Boolean = tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text in symbols

    private fun at(
        tokens: Tokens,
        offset: Int
    ): Int = (tokens.indexAt(offset + 1) - 1).coerceAtLeast(0)
}
