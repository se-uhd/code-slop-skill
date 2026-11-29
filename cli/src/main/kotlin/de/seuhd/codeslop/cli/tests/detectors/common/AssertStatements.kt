package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.statementEnd

internal object AssertStatements {
    private const val KEYWORD = "assert"

    /**
     * The conditions of the `assert` statements of [file], in a language whose reserved words include `assert`, such
     * as Python. A condition ends with its statement or at the comma before the message of the statement.
     */
    fun conditions(file: SourceFile): List<IntRange> {
        val tokens = file.tokens
        if (KEYWORD !in file.language.reserved) return emptyList()
        return tokens.indices
            .filter { tokens.isWord(it, KEYWORD) && it < tokens.size - 1 }
            .map { keyword ->
                val end = tokens.statementEnd(keyword)
                val comma = tokens.forward(keyword + 1).takeWhile { it <= end }.firstOrNull { tokens.isSymbol(it, ",") }
                (keyword + 1) until (comma ?: (end + 1))
            }.filter { !it.isEmpty() }
    }
}
