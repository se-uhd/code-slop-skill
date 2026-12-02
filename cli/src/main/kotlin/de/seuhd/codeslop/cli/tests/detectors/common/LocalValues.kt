package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word

internal class Read(
    val name: String,
    val offset: Int
)

internal class LocalValue(
    val range: IntRange,
    val reads: List<Int>,
    val uses: List<Int>
)

internal object LocalValues {
    private val ASSIGNMENTS = setOf("=", ":=")
    private val CALLS = setOf("(", "[")

    /**
     * The local values of [file] that start with a string literal and that [reads] of the same test compare by name.
     * Each has the reads up to the next assignment of the name, and the other uses of the name before the last read.
     */
    fun of(
        file: SourceFile,
        reads: List<Read>,
        tests: Lazy<TestSpans>
    ): List<LocalValue> {
        val names = reads.groupBy({ it.name }, { it.offset })
        val tokens = file.tokens
        val assignments =
            tokens.indices.filter { index ->
                assignment(tokens, index) && tokens.enclosing(index)?.let(tokens::get)?.text !in CALLS
            }
        return assignments.mapNotNull { index ->
            val name = tokens.word(index - 1)
            val offsets = name?.let(names::get)
            if (name == null || offsets == null || tokens.getOrNull(index + 1)?.kind != Token.Kind.STRING) {
                return@mapNotNull null
            }
            val next = assignments.firstOrNull { it > index && tokens.word(it - 1) == name }
            val scope = tokens[index].start until (next?.let { tokens[it].start } ?: file.text.length)
            val test = tests.value.of(scope.first)
            val visible = { offset: Int -> offset in scope && tests.value.of(offset) == test }
            val reads = offsets.filter(visible)
            val last = reads.maxOrNull() ?: return@mapNotNull null
            val value = tokens[index].start until tokens[tokens.statementEnd(index)].end
            LocalValue(value, reads, uses(file, name).filter { visible(it) && it < last })
        }
    }

    private fun assignment(
        tokens: Tokens,
        index: Int
    ): Boolean = tokens.getOrNull(index)?.takeIf { it.kind == Token.Kind.SYMBOL }?.text in ASSIGNMENTS

    /** The offsets of the reads of the variable [name] in [file]: its words, or its expansions in the shell. */
    fun uses(
        file: SourceFile,
        name: String
    ): List<Int> {
        val tokens = file.tokens
        if (file.language.syntax !is Syntax.Shell) {
            val words =
                tokens.indices.filter { index ->
                    tokens[index].isWord(name) && !tokens.isSymbol(index - 1, ".") && !assignment(tokens, index + 1)
                }
            return words.map { tokens[it].start }
        }
        val comments = Ranges(file.comments.map { it.range })
        val expansions = Regex($$"""\$\{?$$name\b""").findAll(file.text).map { it.range.first }
        return expansions.filter { it !in comments }.toList()
    }
}
