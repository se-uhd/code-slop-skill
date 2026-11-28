package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val VITEST = "typescript/vitest"
private const val JEST = "typescript/jest"
private const val PLAYWRIGHT = "typescript/playwright"
private const val NODE_TEST = "typescript/node-test"
private const val NODE = "typescript/node"

private val PLAYWRIGHT_MATCHERS =
    setOf(
        "toBeVisible",
        "toBeHidden",
        "toHaveText",
        "toContainText",
        "toHaveURL",
        "toHaveTitle",
        "toHaveCount",
        "toBeAttached",
        "toBeFocused",
        "toBeInViewport",
        "toHaveScreenshot",
        "toPass",
        "toHaveAccessibleName",
        "toHaveRole",
        "toHaveCSS",
        "toHaveJSProperty",
        "toBeChecked",
        "toBeEnabled",
        "toBeDisabled",
        "toBeEditable",
        "toBeEmpty",
        "toHaveAttribute",
        "toHaveClass",
        "toHaveId",
        "toHaveValue",
        "toHaveValues",
        "toBeOK",
        "toHaveAccessibleDescription",
        "toHaveAccessibleErrorMessage",
        "toMatchAriaSnapshot",
        "toContainClass"
    )

class VitestFocusedTest : FocusedTest(VITEST)

class VitestSkippedTest : SkippedTest(VITEST, contextPosition = 0)

class VitestThrowWithoutType : ThrowWithoutType(VITEST)

class VitestExpectWithoutMatcher : ExpectWithoutMatcher(VITEST)

class VitestAsyncWithoutAwait : AsyncWithoutAwait(VITEST, emptySet())

class VitestSnapshot : Snapshot(VITEST)

class VitestCallCounts : CallCounts(VITEST)

class VitestTrivialExpect : TrivialExpect(VITEST)

class VitestWeakExpect : WeakExpect(VITEST)

/** F6: the option `retry` of a test, a suite, or the configuration runs a failed test again, also only in CI. */
class VitestRetry : RetryOption(VITEST, "retry")

class JestFocusedTest : FocusedTest(JEST)

class JestSkippedTest : SkippedTest(JEST, contextPosition = null)

class JestThrowWithoutType : ThrowWithoutType(JEST)

class JestExpectWithoutMatcher : ExpectWithoutMatcher(JEST)

class JestAsyncWithoutAwait : AsyncWithoutAwait(JEST, emptySet())

class JestSnapshot : Snapshot(JEST)

class JestCallCounts : CallCounts(JEST)

class JestTrivialExpect : TrivialExpect(JEST)

class JestWeakExpect : WeakExpect(JEST)

class JestRetry :
    PatternDetector("F6", JEST, """\bjest\.retryTimes\s*\(""", "A retry hides a flaky test. Fix the cause.")

class PlaywrightFocusedTest : FocusedTest(PLAYWRIGHT)

class PlaywrightSkippedTest : SkippedTest(PLAYWRIGHT, contextPosition = 1)

class PlaywrightExpectWithoutMatcher : ExpectWithoutMatcher(PLAYWRIGHT)

class PlaywrightAsyncWithoutAwait : AsyncWithoutAwait(PLAYWRIGHT, PLAYWRIGHT_MATCHERS, steps = true)

class PlaywrightTrivialExpect : TrivialExpect(PLAYWRIGHT)

class PlaywrightThrowWithoutType : ThrowWithoutType(PLAYWRIGHT)

/** F6: `retries` above 0, also only in CI, such as `retries: process.env.CI ? 2 : 0` of the Playwright template. */
class PlaywrightRetry : RetryOption(PLAYWRIGHT, "retries")

/**
 * F6: the option [key] with a count above 0 in its value, also in only one branch, such as `process.env.CI ? 2 : 0`. A
 * name in the value counts with the number of its `const` in the file, such as `RETRIES` of `const RETRIES = 2`.
 */
abstract class RetryOption(
    final override val profile: String,
    private val key: String
) : Detector {
    override val rule = "F6"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val constants =
            tokens.indices
                .filter { tokens.isWord(it - 1, "const") && tokens.isSymbol(it + 1, "=") }
                .filter { tokens.getOrNull(it + 2)?.kind == Token.Kind.NUMBER && !tokens.isSymbol(it + 3, ".") }
                .associate { tokens[it].text to tokens[it + 2].text }
        return tokens.indices
            .filter { tokens.isWord(it, key) && tokens.isSymbol(it + 1, ":") }
            .filter { start ->
                tokens
                    .forward(start + 2)
                    .takeWhile { !tokens.isSymbol(it, ",") && !tokens.isSymbol(it, "}") }
                    .any { index ->
                        val token = tokens[index]
                        val number = if (token.kind == Token.Kind.NUMBER) token.text else constants[tokens.word(index)]
                        (number?.toDoubleOrNull() ?: 0.0) > 0 && !tokens.isSymbol(index - 1, ".")
                    }
            }.map { Finding(tokens.line(it), "A retry hides a flaky test. Fix the cause of the flakiness.") }
    }
}

/** I5: `waitForTimeout`, which waits a fixed time where a web-first assertion waits for the page. */
class PlaywrightSleep :
    CallDetector(
        "I5",
        PLAYWRIGHT,
        "A fixed wait makes the test slow and flaky. Wait for the element or the response."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean = call.simpleName == "waitForTimeout" && !file.loops.polling(file.tokens[call.link.index].start)
}

/** N6 and N5 of node:test, which marks a focused or skipped test with an option or a method. */
class NodeTestFocusedTest :
    PatternDetector(
        "N6",
        NODE_TEST,
        """\b(?:test|it|describe|suite)\.only\s*\(|\bonly\s*:\s*true""",
        "A focused test turns off the other tests under --test-only. Remove it."
    )

/** N5: a test that is skipped or a todo by a method or an option, or that calls `t.skip()` without a reason. */
class NodeTestSkippedTest : Detector {
    override val rule = "N5"
    override val profile = NODE_TEST

    private val pattern = Regex("""\b(?:test|it|describe|suite)\.(?:skip|todo)\s*\(|\bskip\s*:\s*true""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val marked = pattern.findAll(file.code).map { file.lineOf(it.range.first) }.toList()
        val skipped = Script.contextSkips(file, 0).map { file.tokens.line(it.start) }
        return (marked + skipped).distinct().sorted().map { Finding(it, "A skipped test. Fix it, or delete it.") }
    }
}

internal object NodeAssert {
    private val MODULES = setOf("assert", "assert/strict")

    fun method(
        file: SourceFile,
        call: Call
    ): String? {
        val links =
            call.chain.links
                .take(call.position + 1)
                .map { it.name }
        val resolved = file.imports.resolve(links.first())
        val module = resolved.substringBeforeLast('.', resolved)
        val member = resolved.substringAfterLast('.', "")
        val bound = file.imports.binds(links.first())
        val target =
            resolved in MODULES || (module in MODULES && member in setOf("default", "strict")) ||
                (!bound && links.first() == "assert")
        val rest = links.drop(1).filter { it != "strict" }
        return when {
            target && rest.isEmpty() -> "ok"
            target && rest.size == 1 -> rest.single()
            bound && module in MODULES && links.size == 1 -> member
            else -> null
        }
    }
}

/** N9: `assert.throws` or `assert.rejects` without a matcher, with a message in its place, or with `Error`. */
class NodeTestAnyError :
    CallDetector(
        "N9",
        NODE_TEST,
        "The assertion passes for any error, because it has no matcher, only a message, or the class Error. Pass " +
            "the error class, a regular expression, or a validation function."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments
        val second = arguments.getOrNull(1)
        val message = second?.let { file.code[tokens[it.first].start] } in QUOTES
        val error = second?.let { it.count() == 1 && tokens.isWord(it.first, "Error") } == true
        return NodeAssert.method(file, call) in setOf("throws", "rejects") && call.link.calls.size == 1 &&
            (arguments.size < 2 || message || error)
    }

    private companion object {
        private val QUOTES = setOf('\'', '"', '`')
    }
}

class NodeTestTrivialAssertion :
    CallDetector(
        "T3",
        NODE_TEST,
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments
        return when (NodeAssert.method(file, call)) {
            "ok" -> arguments.firstOrNull()?.let { Expressions.constant(tokens, it) } == true
            in COMPARISONS -> arguments.size >= 2 && Expressions.pair(tokens, arguments[0], arguments[1])
            else -> false
        }
    }

    private companion object {
        private val COMPARISONS = setOf("equal", "strictEqual", "deepEqual", "deepStrictEqual")
    }
}

/** I5: a timer that waits, from `setTimeout(callback, ms)` or the `setTimeout(ms)` of `timers/promises`. */
class NodeSleep :
    CallDetector("I5", NODE, "A fixed wait makes the test slow and flaky. Wait for the event, or use fake timers.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val promises = call.name.startsWith("timers/promises.")
        val delay = call.arguments.getOrNull(if (promises) 0 else 1)
        val waits = delay != null && !(delay.count() == 1 && tokens[delay.first].text == "0")
        return (call.simpleName == "setTimeout" || call.name == "timers/promises.setTimeout") && waits &&
            !file.loops.polling(tokens[call.link.index].start)
    }
}

/** I2: the call count of a mock function of node:test. */
class NodeTestCallCounts :
    PatternDetector(
        "I2",
        NODE_TEST,
        """\.mock\.callCount\s*\(\s*\)|\.mock\.calls\.length\b""",
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome.",
        Severity.CANDIDATE
    )

/** N3: `assert.rejects` or `assert.doesNotReject` returns a promise, which fails the test only when it is awaited. */
class NodeTestAsyncWithoutAwait :
    CallDetector(
        "N3",
        NODE_TEST,
        "The assertion is asynchronous, and nobody awaits it, so it never fails the test. Add await."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean =
        NodeAssert.method(file, call) in setOf("rejects", "doesNotReject") &&
            !Script.awaited(file.tokens, call.chain.start)
}

class NodeClock :
    PatternDetector(
        "F2",
        NODE,
        """\bDate\.now\(\)|\bnew Date\(\s*\)""",
        "The test reads the clock.",
        Severity.CANDIDATE
    )

class NodePositionalArguments :
    PatternDetector(
        "I12",
        NODE,
        """\bargs\[\d+\]""",
        "A fake reads arguments by position, so reordering the flags fails the test.",
        Severity.CANDIDATE
    )

class NodeFileWrite :
    PatternDetector(
        "T7",
        NODE,
        """\bwrite(?:FileSync|File)\s*\([^\n]*(?i:golden|snapshot|expected|fixture)""",
        "The test writes a file. Check that it never rewrites its own golden file.",
        Severity.CANDIDATE
    )
