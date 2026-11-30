package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosing
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.TestRanges

internal class Inputs(
    file: SourceFile,
    checks: List<IntRange>,
    values: List<IntRange>
) {
    private val tests =
        file.tokens.let { tokens -> TestRanges(file).ranges.map { tokens[it.first].start until tokens[it.last].end } }
    private val starts = IntArray(tests.size) { tests[it].first }
    private val texts: List<Map<String, Int>>

    init {
        val checked = Ranges(checks + expected(file, values))
        val found = List(tests.size) { mutableMapOf<String, Int>() }
        for (span in file.strings - file.documentation) {
            val test = if (span.start in checked) null else test(span.start)
            test?.let { found[it].putIfAbsent(Phrases.normalize(file.text.substring(span.range)), span.start) }
        }
        texts = found
    }

    /**
     * Whether the test around [span] supplies the normalized [text] itself before it, in a string literal outside every
     * check, such as the input of the code under test or the result of a stub.
     */
    fun supplies(
        span: Span,
        text: String
    ): Boolean = test(span.start)?.let { texts[it][text] }?.let { it < span.start } == true

    private fun test(offset: Int): Int? {
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return index.takeIf { it >= 0 && offset in tests[it] }
    }

    private fun expected(
        file: SourceFile,
        values: List<IntRange>
    ): List<IntRange> {
        val tokens = file.tokens
        val compared =
            values
                .mapNotNull { range ->
                    tokens.indexAt(range.first).takeIf {
                        it < tokens.size &&
                            tokens[it].end == range.last + 1
                    }
                }.mapNotNull { index ->
                    tokens.word(index)?.let { name -> test(tokens[index].start)?.let { it to name } }
                }.toSet()
        return tokens.indices
            .asSequence()
            .filter { tokens.isSymbol(it, "=") || tokens.isSymbol(it, ":=") }
            .filter { tokens.getOrNull(it + 1)?.kind == Token.Kind.STRING }
            .filter { tokens.enclosing(it)?.let(tokens::get)?.text !in CALLS }
            .filter { index -> tokens.word(index - 1)?.let { test(tokens[index].start) to it } in compared }
            .map { tokens[it + 1].start until tokens[tokens.statementEnd(it + 1)].end }
            .toList()
    }

    companion object {
        /**
         * The characters of [file] in the expectations of its test doubles: the calls of [doubles] with the later calls
         * of their chains, up to a call that gives the double its result.
         */
        fun doubles(
            file: SourceFile,
            doubles: Profile.Doubles
        ): List<IntRange> {
            if (doubles.checks.isEmpty()) return emptyList()
            val tokens = file.tokens
            return file.calls
                .map { it.chain }
                .distinctBy { it.start }
                .flatMap { chain -> checked(tokens, chain, doubles) }
                .map { tokens[it.first].start until tokens[it.last].end }
        }

        private val CALLS = setOf("(", "[")

        private fun checked(
            tokens: Tokens,
            chain: Chain,
            doubles: Profile.Doubles
        ): List<IntRange> {
            var checking = false
            return chain.links.mapNotNull { link ->
                checking = doubles.checks(link.name) || (checking && !doubles.results(link.name))
                val last = (link.calls + listOfNotNull(link.lambda)).maxOfOrNull(tokens::partner)
                if (checking && last != null && last > link.index) link.index..last else null
            }
        }
    }
}
