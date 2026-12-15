package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.statementEnd

internal object AssertStatements {
    private const val KEYWORD = "assert"

    /**
     * The conditions of the `assert` statements in [file], for a language that reserves the word `assert`, such as
     * Python. A condition ends at the end of its statement or at the comma before the message.
     */
    fun conditions(file: SourceFile): List<IntRange> {
        val tokens = file.tokens
        return statements(file)
            .map { statement ->
                val keyword = statement.first
                val outer = tokens.enclosing(keyword)
                val comma = statement.firstOrNull { tokens.isSymbol(it, ",") && tokens.enclosing(it) == outer }
                (keyword + 1) until (comma ?: (statement.last + 1))
            }.filter { !it.isEmpty() }
    }

    /** The `assert` statements in [file], each from the keyword to the end of the statement, message included. */
    fun statements(file: SourceFile): List<IntRange> {
        val tokens = file.tokens
        val statements = KEYWORD in file.language.reserved
        return tokens.indices.filter { statements && tokens.isWord(it, KEYWORD) }.map { it..tokens.statementEnd(it) }
    }
}
