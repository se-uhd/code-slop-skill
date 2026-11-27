package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.ScanContext

private const val MESSAGE =
    "Call counts and call order break on a refactoring that keeps the behavior. Assert the outcome, or allow it " +
        "when the interaction is the requirement."

/** Whether [range] is a count of calls that a plain verification already expresses: 0 as never, or 1 as once. */
internal fun plainCount(
    tokens: Tokens,
    range: IntRange?
): Boolean = range != null && range.count() == 1 && tokens[range.first].text in setOf("0", "1")

/**
 * I2: call counts and call order with Mockito. A check that nothing happened, such as `never()`, `times(0)`, or
 * `verifyNoInteractions`, checks an outcome, and `times(1)` is the plain `verify`.
 */
class MockitoInteractions : CallDetector("I2", "kotlin/mockito", MESSAGE) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean =
        call.position == 0 &&
            when (call.simpleName) {
                "inOrder", "mockingDetails" -> true
                "times" -> !plainCount(file.tokens, call.arguments.singleOrNull())
                else -> false
            }
}

/** I2: call counts and call order with MockK. `exactly = 0`, `exactly = 1`, and `confirmVerified` are no finding. */
class MockkInteractions : CallDetector("I2", "kotlin/mockk", MESSAGE) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val exactly =
            call.arguments.firstOrNull { tokens.isWord(it.first, "exactly") && tokens.isSymbol(it.first + 1, "=") }
        return call.position == 0 &&
            when (call.simpleName) {
                "verifyOrder", "verifySequence" -> true
                "verify" -> exactly != null && !plainCount(tokens, (exactly.first + 2)..exactly.last)
                else -> false
            }
    }
}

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
