package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.Phrases
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/** The string literals of a test file that an assertion compares, outside the checks that a text is absent. */
internal object AssertedTexts {
    private val assertion =
        Regex(
            """assert|expect|should|isEqualTo|contains|Contains|hasMessage|startsWith|endsWith|HasPrefix|HasSuffix|""" +
                """Equal|XCTAssert|\bgrep\b|\[\[|\[\s|==|!="""
        )
    private val absence =
        Regex("""doesNotContain|\.not\.|!\s*strings\.|NotContains|assertFalse|refute_|!\s*grep|doesNotMatch|notMatch""")

    fun of(file: SourceFile): List<Pair<Span, String>> =
        file.strings
            .filter { span ->
                val line = file.lines[file.lineOf(span.start) - 1]
                assertion.containsMatchIn(line) && !absence.containsMatchIn(line)
            }.map { it to Phrases.normalize(file.text.substring(it.range)) }

    /**
     * The asserted texts of [file] with at least [minWords] words that the production code spells out, or with
     * [spelled] false those that it does not. A production phrase counts with as many words as rule I1 asks for.
     */
    fun of(
        file: SourceFile,
        context: ScanContext,
        minWords: Int,
        spelled: Boolean
    ): List<Pair<Span, String>> {
        val asserted = of(file).filter { (_, text) -> Phrases.words(text) >= minWords }
        if (asserted.isEmpty()) return emptyList()
        val productionMinWords = context.ruleConfig(I1).int("min-words") ?: I1_MIN_WORDS
        val production = context.productionPhrases(file.language.id).filter { Phrases.words(it) >= productionMinWords }
        return asserted.filter { (_, text) -> production.any { it in text || text in it } == spelled }
    }

    const val I1 = "I1"
    const val I1_MIN_WORDS = 3
}

/** I1: an asserted text that the production code spells out as well, so the two copies can drift apart. */
class TextSpelledTwice : Detector {
    override val rule = "I1"
    override val profile = Detector.ANY

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val minWords = context.ruleConfig(rule).int("min-words") ?: AssertedTexts.I1_MIN_WORDS
        return AssertedTexts
            .of(file, context, minWords, spelled = true)
            .map { (span, text) -> Hit(file.lineOf(span.start), message(text)) }
            .distinct()
    }

    private fun message(text: String) =
        "The test spells out \"${text.take(MAX_QUOTE)}\" as the production code does, so the copies drift apart. " +
            "Assert what the text means, or allow it with the document that defines the text."

    private companion object {
        const val MAX_QUOTE = 60
    }
}

/** I1b: prose in an assertion that no production string contains, which may be incidental text. */
class ProseInAssertion : Detector {
    override val rule = "I1b"
    override val profile = Detector.ANY
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val minWords = context.ruleConfig(rule).int("min-words") ?: DEFAULT_MIN_WORDS
        return AssertedTexts
            .of(file, context, minWords, spelled = false)
            .map { (span, _) -> Hit(file.lineOf(span.start), "The test compares prose. Is the text a contract?") }
            .distinct()
    }

    private companion object {
        const val DEFAULT_MIN_WORDS = 5
    }
}
