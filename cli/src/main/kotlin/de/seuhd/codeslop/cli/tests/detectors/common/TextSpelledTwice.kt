package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext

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
        AssertedTexts
            .of(file, context)
            .map { [span, text] -> DetectorIssue(file.lineOf(span.start), message(text)) }
            .distinct()

    private fun message(text: String) =
        "The test spells out \"$text\" as the production code does. A change of the wording " +
            "fails the test. Assert what the text means, or allow it with the document that defines the text."
}
