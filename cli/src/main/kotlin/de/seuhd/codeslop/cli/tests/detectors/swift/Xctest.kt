package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.neverNull
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SkipDetector

private const val PROFILE = "swift/xctest"

internal object Conditions {
    /** The constant value of the condition [range], such as true for `1 == 1` or `x == x`, or null if unknown. */
    fun value(
        tokens: Tokens,
        range: IntRange
    ): Boolean? =
        when {
            range.isEmpty() -> null
            tokens.isSymbol(range.first, "!") -> value(tokens, (range.first + 1)..range.last)?.not()
            range.size == 1 && tokens.isWord(range.first, "true", "false") -> tokens.isWord(range.first, "true")
            else -> comparison(tokens, range)
        }

    private fun comparison(
        tokens: Tokens,
        range: IntRange
    ): Boolean? {
        val operator = range.singleOrNull { tokens.isSymbol(it, "==") || tokens.isSymbol(it, "!=") }
        val equal = operator?.let { equal(tokens, range.first until it, (it + 1)..range.last) }
        return equal?.let { if (tokens.isSymbol(operator, "==")) it else !it }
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

/**
 * `neverfail-test`: `XCTSkip()` without a reason, and `XCTSkipIf` or `XCTSkipUnless` with a condition that always
 * skips.
 */
class XctestSkipWithoutReason :
    CallDetector("neverfail-test", PROFILE, "A skip without a reason. Pass the reason."),
    SkipDetector {
    override fun reasoned(file: SourceFile): List<Int> =
        file.calls
            .filter { call -> call.position == 0 && !matches(file, call) }
            .filter { call ->
                when (call.simpleName) {
                    SKIP -> reason(file, call, 0)
                    SKIP_IF, SKIP_UNLESS -> reason(file, call, 1)
                    else -> false
                }
            }.map { it.offset }

    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val value = { call.arguments.firstOrNull()?.let { Conditions.value(file.tokens, it) } }
        return call.position == 0 &&
            when (call.simpleName) {
                SKIP -> !reason(file, call, 0)
                SKIP_IF -> value() == true
                SKIP_UNLESS -> value() == false
                else -> false
            }
    }

    private fun reason(
        file: SourceFile,
        call: Call,
        position: Int
    ): Boolean {
        val argument = call.arguments.getOrNull(position) ?: return false
        val token = argument.takeIf { it.size == 1 }?.let { file.tokens[it.first] }
        return token?.kind != Token.Kind.STRING || token.text.isNotBlank()
    }

    private companion object {
        const val SKIP = "XCTSkip"
        const val SKIP_IF = "XCTSkipIf"
        const val SKIP_UNLESS = "XCTSkipUnless"
    }
}

/**
 * `fixed-wait`: a fixed sleep, a run loop that runs until a date, and a block that a queue runs after a delay only to
 * fulfill an expectation that the test waits for. A run loop that runs once before a date returns at its first event,
 * so it does not count. Nor does a sleep in a child task of a task group that takes the first result with `next()` and
 * then calls `cancelAll()`. Such a sleep races the other children and sets the deadline of a wait for an event.
 */
class XctestSleep :
    CallDetector(
        "fixed-wait",
        PROFILE,
        "A fixed sleep makes the test slow and flaky. Wait for an expectation instead."
    ) {
    override val standIn get() = true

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
        val waits = (sleep && !Delays.deadline(file, call)) || runLoop || fulfills
        return waits && !file.loops.polling(file.tokens[call.link.index].start)
    }
}

/**
 * `fixed-wait` as a warning: a block that a queue runs after a delay and that acts on the system under test, such as a
 * call that frees a resource that the code waits for. Whether the code receives the event in time depends on the delay.
 */
class XctestDelayedAction :
    CallDetector(
        "fixed-wait",
        PROFILE,
        "The outcome depends on the time, because a block runs after a fixed delay. Trigger the event when the " +
            "code waits."
    ) {
    override val severity = Severity.WARNING
    override val standIn get() = true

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
    private val GROUPS = setOf("withTaskGroup", "withThrowingTaskGroup")
    private val CHILDREN = setOf("addTask", "addTaskUnlessCancelled")

    /**
     * Whether [call] is in a child task of a task group that races at least one other child: The group takes the first
     * result with `next()` and then cancels the other children with `cancelAll()`.
     */
    fun deadline(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val lambdas = file.calls.filter { it.link.lambda != null }.associateBy { it.link.lambda }
        val around = { start: Int -> tokens.enclosings(start).mapNotNull { lambdas[it] } }
        val child = around(call.chain.start).firstOrNull { it.simpleName in CHILDREN }
        val group = child?.let { found -> around(found.chain.start).firstOrNull { it.simpleName in GROUPS } }
        val calls = file.calls.filter { group != null && group in around(it.chain.start) }.map { it.simpleName }
        return calls.count { it in CHILDREN } > 1 && "next" in calls && "cancelAll" in calls
    }

    /** The body of the block that [call] passes to `asyncAfter(deadline:)` or `asyncAfter(wallDeadline:)`, or null. */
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

    /** Whether each statement of [body] only calls `fulfill()` on an expectation. */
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
 * `neverfail-test`: an assertion that cannot fail: a constant condition, a value compared with itself, two
 * compared literals, also with a comparison that holds for equal values, such as `XCTAssertLessThanOrEqual`, and `nil`
 * checked for nil.
 */
class XctestTrivialAssertion :
    CallDetector(
        "neverfail-test",
        PROFILE,
        "The assertion cannot fail. Compare the result of the system under test with an independent value."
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
                    first != null && first.size == 1 && tokens.isWord(first.first, "nil")
                }

                "XCTAssertNotNil" -> {
                    first != null && tokens.neverNull(first)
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
