package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.statementEnd

internal object AssertStatements {
    private const val KEYWORD = "assert"

    /**
     * The conditions of the `assert` statements of [file], in a language whose reserved words include `assert`, such
     * as Python. A condition ends with its statement or at the comma before the message of the statement.
     */
    fun conditions(file: SourceFile): List<IntRange> {
        val tokens = file.tokens
        val statements = KEYWORD in file.language.reserved
        return tokens.indices
            .filter { statements && tokens.isWord(it, KEYWORD) }
            .map { keyword ->
                val end = tokens.statementEnd(keyword)
                val outer = tokens.enclosing(keyword)
                val comma = (keyword..end).firstOrNull { tokens.isSymbol(it, ",") && tokens.enclosing(it) == outer }
                (keyword + 1) until (comma ?: (end + 1))
            }.filter { !it.isEmpty() }
    }
}
