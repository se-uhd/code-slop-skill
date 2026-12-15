package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.detectors.common.plainCount

private const val MESSAGE =
    "Call counts and call order break on a refactoring that keeps the behavior. Assert the outcome, or allow it " +
        "when the interaction is the requirement."

/**
 * `checks-calls-not-outcome`: a Mockito check of call counts or call order, also with the bounds `atLeast(n)` and
 * `atMost(n)`. A check that nothing happened, such as `never()`, `times(0)`, or `verifyNoInteractions`, checks an
 * outcome, and `times(1)` equals a plain `verify`, so neither is a finding.
 */
class MockitoInteractions : CallDetector("checks-calls-not-outcome", "kotlin/mockito", MESSAGE) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean =
        call.position == 0 &&
            when (call.simpleName) {
                "inOrder", "mockingDetails" -> true
                "times", "atLeast", "atMost" -> !plainCount(file.tokens, call.arguments.singleOrNull())
                else -> false
            }
}

/**
 * `checks-calls-not-outcome`: a MockK check of call counts with `exactly`, `atLeast`, or `atMost`, or of call order
 * with `verifyOrder` or `verifySequence`. `exactly = 0`, `exactly = 1`, and `confirmVerified` are not findings.
 */
class MockkInteractions : CallDetector("checks-calls-not-outcome", "kotlin/mockk", MESSAGE) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val exactly =
            call.arguments.firstOrNull {
                tokens.isWord(it.first, "exactly", "atLeast", "atMost") && tokens.isSymbol(it.first + 1, "=")
            }
        return call.position == 0 &&
            when (call.simpleName) {
                "verifyOrder", "verifySequence" -> true
                "verify" -> exactly != null && !plainCount(tokens, (exactly.first + 2)..exactly.last)
                else -> false
            }
    }
}

/**
 * `assertion-without-check`: a Mockito `verify(mock)` or `Mockito.verify(mock)` without the verified call checks
 * nothing. A `verify` method of another object, such as `service.verify(code)`, is not a Mockito verification.
 */
class MockitoVerifyWithoutCall :
    CallDetector("assertion-without-check", "kotlin/mockito", "verify without its call checks nothing. Add the call.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val path =
            call.position >= 1 &&
                call.chain.links
                    .asSequence()
                    .take(call.position)
                    .none { it.called }
        val qualified = path && (call.name.startsWith("org.mockito.") || call.name == "Mockito.verify")
        val plain = call.position == 0 && (call.name == "verify" || call.name.startsWith("org.mockito."))
        return call.simpleName == "verify" && call.link.lambda == null && call.rest.isEmpty() && (plain || qualified)
    }
}
