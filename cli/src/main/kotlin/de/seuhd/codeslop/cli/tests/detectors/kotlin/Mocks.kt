package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.CallDetector

private const val MESSAGE =
    "Call counts and call order break on a refactoring that keeps the behavior. Assert the outcome, or allow it " +
        "when the interaction is the requirement."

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

/**
 * N4: `verify(mock)` of Mockito without the call that it verifies checks nothing, also as `Mockito.verify(mock)`. A
 * method named `verify` of another object, such as `service.verify(code)`, is no verification of Mockito.
 */
class MockitoVerifyWithoutCall :
    CallDetector("N4", "kotlin/mockito", "verify without its call checks nothing. Add the call.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val path =
            call.position >= 1 &&
                call.chain.links
                    .take(call.position)
                    .none { it.called }
        val qualified = path && (call.name.startsWith("org.mockito.") || call.name == "Mockito.verify")
        val plain = call.position == 0 && (call.name == "verify" || call.name.startsWith("org.mockito."))
        return call.simpleName == "verify" && call.link.lambda == null && call.rest.isEmpty() && (plain || qualified)
    }
}
