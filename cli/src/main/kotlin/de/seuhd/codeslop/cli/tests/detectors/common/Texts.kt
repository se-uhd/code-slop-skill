package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/**
 * `fragile-test`: an asserted text that the production code also spells out, so a change of the wording
 * fails the test. An asserted text is a string literal that an assertion compares, other than a test name, an assertion
 * message, or a text that the test expects to be absent. The assertion can also compare a local variable that holds the
 * literal, by its name.
 */
class TextSpelledTwice : Detector {
    override val rule = "fragile-test"
    override val profile = Detector.ANY

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        asserted(file, context, rule, spelled = true)
            .map { (span, text) -> DetectorIssue(file.lineOf(span.start), message(text)) }
            .distinct()

    private fun message(text: String) =
        "The test spells out \"$text\" as the production code does. A change of the wording " +
            "fails the test. Assert what the text means, or allow it with the document that defines the text."
}

/**
 * `fragile-test`: prose in an assertion that is not in a production string and may be incidental. A
 * production string counts when it has at least as many words as the `min-words` of `fragile-test`.
 */
class ProseInAssertion : Detector {
    override val rule = "fragile-test"
    override val profile = Detector.ANY
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        asserted(file, context, rule, spelled = false)
            .map { (span, _) ->
                DetectorIssue(file.lineOf(span.start), "The test compares prose. Is the text a contract?")
            }.distinct()
}

private fun asserted(
    file: SourceFile,
    context: ScanContext,
    rule: String,
    spelled: Boolean
) = AssertedTexts.of(
    file,
    context,
    context.ruleConfig(rule).int("min-words") ?: AssertedTexts.PRODUCTION_TEXT_MIN_WORDS,
    spelled = spelled
)
