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
}

/** I1: an asserted text that the production code spells out as well, so the two copies can drift apart. */
class TextSpelledTwice : Detector {
    override val rule = "I1"
    override val profile = Detector.ANY

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val minWords = context.ruleConfig(rule).int("min-words") ?: DEFAULT_MIN_WORDS
        val asserted = AssertedTexts.of(file).filter { (_, text) -> Phrases.words(text) >= minWords }
        if (asserted.isEmpty()) return emptyList()
        val production = context.productionPhrases(file.language.id).filter { Phrases.words(it) >= minWords }
        return asserted
            .filter { (_, text) -> production.any { it in text || text in it } }
            .map { (span, text) -> Hit(file.lineOf(span.start), message(text)) }
            .distinct()
    }

    private fun message(text: String) =
        "The test spells out \"${text.take(MAX_QUOTE)}\" as the production code does, so the copies drift apart. " +
            "Take the text from one source, or assert what the text means."

    private companion object {
        const val DEFAULT_MIN_WORDS = 3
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
            .of(file)
            .filter { (_, text) -> Phrases.words(text) >= minWords }
            .map { (span, _) -> Hit(file.lineOf(span.start), "The test compares prose. Is the text a contract?") }
            .distinct()
    }

    private companion object {
        const val DEFAULT_MIN_WORDS = 5
    }
}
