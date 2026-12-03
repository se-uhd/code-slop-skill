package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/**
 * `repeats-production-text`: an asserted text that the production code spells out as well, so a change of the wording
 * fails the test. An asserted text is a string literal that an assertion compares, but not the name of a test, the
 * message of an assertion, or a text that the test expects to be absent. The assertion can compare a local value with
 * the literal by its name.
 */
class TextSpelledTwice : Detector {
    override val rule = "repeats-production-text"
    override val profile = Detector.ANY

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val minWords = context.ruleConfig(rule).int("min-words") ?: AssertedTexts.PRODUCTION_TEXT_MIN_WORDS
        return AssertedTexts
            .of(file, context, minWords, spelled = true)
            .map { (span, text) -> Finding(file.lineOf(span.start), message(text)) }
            .distinct()
    }

    private fun message(text: String) =
        "The test spells out \"${text.take(MAX_QUOTE)}\" as the production code does, so a change of the wording " +
            "fails the test. Assert what the text means, or allow it with the document that defines the text."

    private companion object {
        const val MAX_QUOTE = 60
    }
}

/**
 * `compares-incidental-prose`: prose in an assertion that no production string contains, which may be incidental text.
 * A production string counts when it has at least as many words as the `min-words` of `repeats-production-text`.
 */
class ProseInAssertion : Detector {
    override val rule = "compares-incidental-prose"
    override val profile = Detector.ANY
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val minWords = context.ruleConfig(rule).int("min-words") ?: DEFAULT_MIN_WORDS
        return AssertedTexts
            .of(file, context, minWords, spelled = false)
            .map { (span, _) -> Finding(file.lineOf(span.start), "The test compares prose. Is the text a contract?") }
            .distinct()
    }

    private companion object {
        const val DEFAULT_MIN_WORDS = 5
    }
}
