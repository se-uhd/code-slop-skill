package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.tests.CallDetector

private const val PROFILE = "swift/xctest"

/** N5: `XCTSkip()` without a reason, and `XCTSkipIf(true)` or `XCTSkipUnless(false)`, which always skip. */
class XctestSkipWithoutReason : CallDetector("N5", PROFILE, "A skip without a reason. Pass the reason.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val first =
            call.arguments
                .firstOrNull()
                ?.takeIf { it.count() == 1 }
                ?.let { tokens[it.first] }
        return call.position == 0 &&
            when (call.simpleName) {
                "XCTSkip" -> call.arguments.isEmpty() || (first?.kind == Token.Kind.STRING && first.text.isBlank())
                "XCTSkipIf" -> first?.isWord("true") == true
                "XCTSkipUnless" -> first?.isWord("false") == true
                else -> false
            }
    }
}

/** I5: a fixed sleep, also by running the run loop until a date. */
class XctestSleep :
    CallDetector("I5", PROFILE, "A fixed sleep makes the test slow and flaky. Wait for an expectation instead.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val name = call.name
        val runLoop =
            name.startsWith("RunLoop.") && call.simpleName == "run" &&
                call.arguments.any { file.tokens.isWord(it.first, "until") }
        val sleep =
            (call.position == 0 && name in setOf("sleep", "usleep")) || name in setOf("Thread.sleep", "Task.sleep")
        return (sleep || runLoop) && !file.loops.polling(file.tokens[call.link.index].start)
    }
}

/** T3: an assertion that cannot fail: a constant condition, a value compared with itself, or two literals. */
class XctestTrivialAssertion :
    CallDetector(
        "T3",
        PROFILE,
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments
        return call.position == 0 &&
            when (call.simpleName) {
                "XCTAssert", "XCTAssertTrue", "XCTAssertFalse" -> {
                    arguments.firstOrNull()?.let { Expressions.trivial(tokens, it) } ==
                        true
                }

                "XCTAssertEqual", "XCTAssertIdentical" -> {
                    arguments.size >= 2 &&
                        Expressions.pair(tokens, arguments[0], arguments[1])
                }

                else -> {
                    false
                }
            }
    }
}
