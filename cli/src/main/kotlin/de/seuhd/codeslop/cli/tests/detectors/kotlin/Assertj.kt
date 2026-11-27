package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "kotlin/assertj"

/** N4: an assertion builder without a terminal call checks nothing. */
class AssertjAssertionWithoutCheck : Detector {
    override val rule = "N4"
    override val profile = PROFILE

    private val builder = Regex("""\bassertThat(?:ThrownBy|Code)?\s*[({]""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        builder
            .findAll(file.code)
            .filter { match ->
                val close = file.closing(match.range.last)
                val next =
                    file.code
                        .substring(close + 1)
                        .trimStart()
                        .firstOrNull()
                close >= 0 && next != '.' && next != '?'
            }.map { Hit(file.lineOf(it.range.first), "The assertion has no check, such as isEqualTo, so it passes.") }
            .toList()
}

/** T3: an assertion that compares a value with itself or checks a literal. */
class AssertjTrivialAssertion :
    PatternDetector(
        "T3",
        PROFILE,
        """\bassertThat\s*\(\s*(?:true\s*\)\s*\.isTrue|false\s*\)\s*\.isFalse)\s*\(|""" +
            """\bassertThat\s*\(\s*([\w.]+)\s*\)\s*\.(?:isEqualTo|isSameAs)\s*\(\s*\1\s*\)""",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    )

/** N9: an expected exception so broad that the test passes for the wrong failure. */
class AssertjBroadException :
    PatternDetector(
        "N9",
        PROFILE,
        """\.(?:isInstanceOf|isExactlyInstanceOf)\s*\(\s*(?:Exception|RuntimeException|Throwable|Error)::class""",
        "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    )

/** N11: a weak assertion where the test knows the exact value. */
class AssertjWeakAssertion :
    PatternDetector(
        "N11",
        PROFILE,
        """\.(?:isNotNull|isNotEmpty|is[2345]xx\w*)\(\s*\)""",
        "A weak assertion. Assert the exact value if the test knows it.",
        Severity.CANDIDATE
    )
