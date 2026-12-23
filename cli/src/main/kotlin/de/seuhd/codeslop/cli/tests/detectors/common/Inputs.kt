package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Token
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
            val test = if (span.start in checked || tests.names(span)) null else tests.of(span.start)
            val text = decoded(file.text.substring(span.range))
            test?.let { texts.getOrPut(it, ::mutableMapOf).putIfAbsent(text, span.start) }
        }
        for (span in given) {
            val text = decoded(file.text.substring(span.range))
            tests.of(span.start)?.let { this.given.getOrPut(it, ::mutableSetOf).add(text) }
        }
    }

    /**
     * The parts of [text] at [span] that the test does not supply in an earlier literal outside every check. Such a
     * literal supplies all of [text] when it contains it, and a run of [MIN_RUN] or more of its words that no
     * [production] phrase matches.
     */
    fun rest(
        span: Span,
        text: String,
        production: (String) -> Boolean
    ): List<String> {
        val words = decoded(text).split(' ').filter { it.isNotEmpty() }
        val supplied =
            tests
                .of(span.start)
                ?.let { test ->
                    texts[test].orEmpty().filterValues { it < span.start }.keys + given[test].orEmpty()
                }.orEmpty()
        val rest = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < words.size) {
            val end =
                (words.size downTo index + 1).firstOrNull { end ->
                    val run = words.subList(index, end).joinToString(" ")
                    val whole = end - index == words.size
                    (whole || (end - index >= MIN_RUN && !production(run))) &&
                        supplied.any { Phrases.contains(it, run) }
                }
            if (end == null) {
                index++
            } else {
                rest += words.subList(start, index).joinToString(" ")
                start = end
                index = end
            }
        }
        rest += words.subList(start, words.size).joinToString(" ")
        return if (start == 0) listOf(text) else rest.filter { it.isNotEmpty() }
    }

    /** Whether [offset] is outside every check, such as a local variable in an argument of the system under test. */
    fun outside(offset: Int): Boolean = offset !in checked

    companion object {
        private const val MIN_RUN = AssertedTexts.PRODUCTION_TEXT_MIN_WORDS
        private val ESCAPES = Regex("""\\[nrt]""")

        private fun decoded(text: String): String = Phrases.normalize(text.replace(ESCAPES, " "))

        /**
         * The character ranges of the expectations of test doubles in [file]. An expectation is a call that [doubles]
         * lists as a check, with the later calls in its chain up to a call that sets the result of the double.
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
    private val tokens = file.tokens
    private val ranges = TestRanges(file).ranges
    private val tests = ranges.map { tokens[it.first].start until tokens[it.last].end }
    private val starts = IntArray(tests.size) { tests[it].first }
    private val names: Set<Int> by lazy {
        ranges
            .mapNotNull { range ->
                range
                    .firstOrNull { index ->
                        val token = tokens[index]
                        token.kind != Token.Kind.WORD && !(token.kind == Token.Kind.SYMBOL && token.text in NAMED)
                    }?.takeIf { tokens[it].kind == Token.Kind.STRING }
            }.toSet()
    }

    /**
     * Whether the string literal at [span] is the name of its test, such as the first argument of `it` or `test` or the
     * string after `@test`. A test name is not a test input.
     */
    fun names(span: Span): Boolean = maxOf(tokens.indexAt(span.start + 1) - 1, 0) in names

    /** The index of the test around [offset], or null outside every test. */
    fun of(offset: Int): Int? {
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return index.takeIf { it >= 0 && offset in tests[it] }
    }

    private companion object {
        private val NAMED = setOf(".", "(", "@")
    }
}
