package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.TestRanges

internal class Inputs(
    file: SourceFile,
    checks: List<IntRange>,
    private val tests: TestSpans,
    given: List<Span>
) {
    private val checked = Ranges(checks)
    private val texts = mutableMapOf<Int, MutableMap<String, Int>>()
    private val given = mutableMapOf<Int, MutableSet<String>>()

    init {
        for (span in file.strings - file.documentation) {
            val test = if (span.start in checked) null else tests.of(span.start)
            val text = Phrases.normalize(file.text.substring(span.range))
            test?.let { texts.getOrPut(it, ::mutableMapOf).putIfAbsent(text, span.start) }
        }
        for (span in given) {
            val text = Phrases.normalize(file.text.substring(span.range))
            tests.of(span.start)?.let { this.given.getOrPut(it, ::mutableSetOf).add(text) }
        }
    }

    /**
     * Whether the test around [span] supplies the normalized [text] itself before it, in a string literal outside every
     * check, such as the input of the code under test or the result of a stub.
     */
    fun supplies(
        span: Span,
        text: String
    ): Boolean =
        tests.of(span.start)?.let { test ->
            texts[test]?.get(text)?.let { it < span.start } == true || given[test]?.contains(text) == true
        } == true

    /** Whether [offset] is outside every check, such as a local value in an argument of the code under test. */
    fun outside(offset: Int): Boolean = offset !in checked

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

internal class TestSpans(
    file: SourceFile
) {
    private val tests =
        file.tokens.let { tokens -> TestRanges(file).ranges.map { tokens[it.first].start until tokens[it.last].end } }
    private val starts = IntArray(tests.size) { tests[it].first }

    /** The index of the test around [offset], or null outside every test. */
    fun of(offset: Int): Int? {
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return index.takeIf { it >= 0 && offset in tests[it] }
    }
}
