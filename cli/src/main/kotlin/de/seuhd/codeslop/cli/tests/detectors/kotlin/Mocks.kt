package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext

private const val MESSAGE =
    "Call counts and call order break on a refactoring that keeps the behavior. Assert the outcome, or allow it " +
        "when the interaction is the requirement."

/** I2: call counts and call order with Mockito. */
class MockitoInteractions :
    PatternDetector(
        "I2",
        "kotlin/mockito",
        """\b(?:inOrder\s*\(|verifyNoMoreInteractions\s*\(|verifyNoInteractions\s*\(|mockingDetails\s*\(|""" +
            """times\s*\(\s*\d+\s*\))""",
        MESSAGE
    )

/** I2: call counts and call order with MockK. */
class MockkInteractions :
    PatternDetector(
        "I2",
        "kotlin/mockk",
        """\b(?:verifyOrder\s*\{|verifySequence\s*\{|confirmVerified\s*\(|verify\s*\(\s*exactly\s*=)""",
        MESSAGE
    )

/** N4: `verify(mock)` of Mockito without the call that it verifies checks nothing. */
class MockitoVerifyWithoutCall : Detector {
    override val rule = "N4"
    override val profile = "kotlin/mockito"

    private val verify = Regex("""(?<!\w)verify\s*\(""")
    private val call = Regex("""^\s*[.{]""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        verify
            .findAll(file.code)
            .filter { match ->
                val close = file.closing(match.range.last)
                close >= 0 && !call.containsMatchIn(file.code.substring(close + 1))
            }.map { Hit(file.lineOf(it.range.first), "verify without its call checks nothing. Add the call.") }
            .toList()
}
