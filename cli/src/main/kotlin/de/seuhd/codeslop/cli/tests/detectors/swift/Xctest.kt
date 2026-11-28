package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "swift/xctest"

internal object Conditions {
    /** Whether [range] is a condition that always holds, such as `true`, `1 == 1`, or `x == x`, or null if unknown. */
    fun value(
        tokens: Tokens,
        range: IntRange
    ): Boolean? {
        if (range.isEmpty()) return null
        if (tokens.isSymbol(range.first, "!")) return value(tokens, (range.first + 1)..range.last)?.not()
        val comparison = range.filter { tokens.isSymbol(it, "==") || tokens.isSymbol(it, "!=") }.singleOrNull()
        val left = comparison?.let { range.first until it }
        val right = comparison?.let { (it + 1)..range.last }
        return when {
            range.count() == 1 && tokens.isWord(range.first, "true") -> true
            range.count() == 1 && tokens.isWord(range.first, "false") -> false
            comparison == null || left == null || right == null -> null
            else -> equal(tokens, left, right)?.let { if (tokens.isSymbol(comparison, "==")) it else !it }
        }
    }

    private fun equal(
        tokens: Tokens,
        left: IntRange,
        right: IntRange
    ): Boolean? =
        when {
            Expressions.same(tokens, left, right) -> {
                true
            }

            Expressions.literal(tokens, left) && Expressions.literal(tokens, right) -> {
                tokens.render(left) == tokens.render(right)
            }

            else -> {
                null
            }
        }
}

/** N5: `XCTSkip()` without a reason, and `XCTSkipIf` or `XCTSkipUnless` with a condition that always skips. */
class XctestSkipWithoutReason : CallDetector("N5", PROFILE, "A skip without a reason. Pass the reason.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val condition = call.arguments.firstOrNull()
        val first = condition?.takeIf { it.count() == 1 }?.let { tokens[it.first] }
        val value = condition?.let { Conditions.value(tokens, it) }
        return call.position == 0 &&
            when (call.simpleName) {
                "XCTSkip" -> call.arguments.isEmpty() || (first?.kind == Token.Kind.STRING && first.text.isBlank())
                "XCTSkipIf" -> value == true
                "XCTSkipUnless" -> value == false
                else -> false
            }
    }
}

/**
 * I5: a fixed sleep, a run loop that runs until a date, and a block that a queue runs after a delay only to fulfill an
 * expectation, which the test then waits for. A run loop that runs once before a date returns at its first event.
 */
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
        val fulfills = Delays.block(file, call)?.let { Delays.fulfillsOnly(file.tokens, it) } == true
        return (sleep || runLoop || fulfills) && !file.loops.polling(file.tokens[call.link.index].start)
    }
}

/**
 * I5 as a candidate: a block that a queue runs after a delay and that acts on the code under test, such as a call that
 * frees a resource that the code waits for. The delay decides whether the code sees the event in time.
 */
class XctestDelayedAction :
    CallDetector(
        "I5",
        PROFILE,
        "A block runs after a fixed delay, so the outcome depends on the time. Trigger the event when the code waits."
    ) {
    override val severity = Severity.CANDIDATE

    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val block = Delays.block(file, call)
        return block != null && !Delays.fulfillsOnly(file.tokens, block) &&
            !file.loops.polling(file.tokens[call.link.index].start)
    }
}

internal object Delays {
    /** The body of the block of `asyncAfter(deadline:)` or `asyncAfter(wallDeadline:)` of a queue, or null. */
    fun block(
        file: SourceFile,
        call: Call
    ): IntRange? {
        val tokens = file.tokens
        val execute =
            call.arguments.firstOrNull {
                tokens.isWord(it.first, "execute") &&
                    tokens.isSymbol(it.first + 2, "{")
            }
        val open = call.link.lambda ?: execute?.let { it.first + 2 }
        return if (call.simpleName == "asyncAfter" && call.position > 0 && open != null) tokens.inside(open) else null
    }

    /** Whether the statements of [body] only call `fulfill()` of expectations. */
    fun fulfillsOnly(
        tokens: Tokens,
        body: IntRange
    ): Boolean {
        val statements =
            generateSequence(body.first.takeIf { it <= body.last }) { index ->
                ((Chain.at(tokens, index)?.end ?: index) + 1).takeIf { it <= body.last }
            }.filterNot { tokens.isSymbol(it, ";") }.toList()
        return statements.isNotEmpty() &&
            statements.all { start ->
                val chain = Chain.at(tokens, start)
                chain != null && chain.links.size == 2 && chain.links.last().name == "fulfill" &&
                    chain.arguments(chain.links.last()).isEmpty() && chain.links.last().called
            }
    }
}

/**
 * T3: an assertion that cannot fail: a constant condition, a value compared with itself or two literals, also in a
 * comparison that holds for equal values, and `nil` checked for nil.
 */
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
        val first = arguments.firstOrNull()
        return call.position == 0 &&
            when (call.simpleName) {
                "XCTAssert", "XCTAssertTrue", "XCTAssertFalse" -> {
                    first?.let { Expressions.trivial(tokens, it) } == true
                }

                in COMPARISONS -> {
                    arguments.size >= 2 && Expressions.pair(tokens, arguments[0], arguments[1])
                }

                "XCTAssertNil" -> {
                    first != null && first.count() == 1 && tokens.isWord(first.first, "nil")
                }

                "XCTAssertNotNil" -> {
                    first != null && Expressions.literal(tokens, first) && !tokens.isWord(first.first, "nil")
                }

                else -> {
                    false
                }
            }
    }

    private companion object {
        private val COMPARISONS =
            setOf(
                "XCTAssertEqual",
                "XCTAssertIdentical",
                "XCTAssertGreaterThanOrEqual",
                "XCTAssertLessThanOrEqual"
            )
    }
}
