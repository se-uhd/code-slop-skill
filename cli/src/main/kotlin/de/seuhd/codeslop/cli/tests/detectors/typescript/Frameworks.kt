package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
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

class VitestSkippedTest : SkippedTest(VITEST)

class VitestThrowWithoutType : ThrowWithoutType(VITEST)

class VitestExpectWithoutMatcher : ExpectWithoutMatcher(VITEST)

class VitestAsyncWithoutAwait : AsyncWithoutAwait(VITEST, emptySet())

class VitestSnapshot : Snapshot(VITEST)

class VitestCallCounts : CallCounts(VITEST)

class VitestTrivialExpect : TrivialExpect(VITEST)

class VitestWeakExpect : WeakExpect(VITEST)

/** F6: the option `retry` of a test, a suite, or the configuration runs a failed test again. */
class VitestRetry :
    PatternDetector(
        "F6",
        VITEST,
        """\bretry\s*:\s*[1-9]""",
        "A retry hides a flaky test. Fix the cause of the flakiness."
    )

class JestFocusedTest : FocusedTest(JEST)

class JestSkippedTest : SkippedTest(JEST)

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

class PlaywrightSkippedTest : SkippedTest(PLAYWRIGHT)

class PlaywrightExpectWithoutMatcher : ExpectWithoutMatcher(PLAYWRIGHT)

class PlaywrightAsyncWithoutAwait : AsyncWithoutAwait(PLAYWRIGHT, PLAYWRIGHT_MATCHERS)

class PlaywrightTrivialExpect : TrivialExpect(PLAYWRIGHT)

class PlaywrightThrowWithoutType : ThrowWithoutType(PLAYWRIGHT)

/** F6: `retries` above 0, also only in CI, such as `retries: process.env.CI ? 2 : 0` of the Playwright template. */
class PlaywrightRetry : Detector {
    override val rule = "F6"
    override val profile = PLAYWRIGHT

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "retries") && tokens.isSymbol(it + 1, ":") }
            .filter { start ->
                var index = start + 2
                var retries = false
                while (index < tokens.size && !tokens.isSymbol(index, ",") && !tokens.isSymbol(index, "}")) {
                    val token = tokens[index]
                    if (token.kind == Token.Kind.NUMBER &&
                        token.text.toDoubleOrNull()?.let { it > 0 } == true
                    ) {
                        retries = true
                    }
                    index = if (tokens.partner(index) > index) tokens.partner(index) + 1 else index + 1
                }
                retries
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
        """\b(?:test|it|describe)\.only\s*\(|\bonly\s*:\s*true""",
        "A focused test turns off the other tests under --test-only. Remove it."
    )

class NodeTestSkippedTest :
    PatternDetector(
        "N5",
        NODE_TEST,
        """\b(?:test|it|describe)\.(?:skip|todo)\s*\(|\bskip\s*:\s*true""",
        "A skipped test. Fix it, or delete it."
    )

/** N9: `assert.throws` or `assert.rejects` without a matcher, or with a message in its place. */
class NodeTestAnyError : Detector {
    override val rule = "N9"
    override val profile = NODE_TEST

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Regex("""\bassert\.(?:throws|rejects)\s*\(""")
            .findAll(file.code)
            .filter { anyError(file, it.range.last) }
            .map { Finding(file.lineOf(it.range.first), MESSAGE) }
            .toList()

    private fun anyError(
        file: SourceFile,
        open: Int
    ): Boolean {
        val close = file.closing(open)
        if (close < 0) return false
        val arguments = topLevelArguments(file.code.substring(open + 1, close))
        val second = arguments.getOrNull(1)?.trim().orEmpty()
        return arguments.size < 2 || second.startsWith("'") || second.startsWith("\"") || second.startsWith("`")
    }

    private fun topLevelArguments(text: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var start = 0
        text.forEachIndexed { i, c ->
            when (c) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) parts += text.substring(start, i).also { start = i + 1 }
            }
        }
        parts += text.substring(start)
        return parts.filter { it.isNotBlank() }
    }

    private companion object {
        const val MESSAGE =
            "The assertion passes for any error, because it has no matcher or only a message. Pass the error " +
                "class, a regular expression, or a validation function."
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
        return call.chain.links
            .first()
            .name == "assert" && call.position <= 1 &&
            when (if (call.position == 0) "ok" else call.simpleName) {
                "ok" -> arguments.firstOrNull()?.let { Expressions.constant(tokens, it) } == true
                in COMPARISONS -> arguments.size >= 2 && Expressions.same(tokens, arguments[0], arguments[1])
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
    PatternDetector(
        "N3",
        NODE_TEST,
        """\bassert\.(?:rejects|doesNotReject)\s*\(""",
        "The assertion is asynchronous, and nobody awaits it, so it never fails the test. Add await."
    ) {
    override fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean {
        val before = file.code.substring(0, match.range.first)
        val statement = before.substring(before.lastIndexOfAny(charArrayOf(';', '{', '}', '\n')) + 1)
        return !Regex("""\b(?:await|return)\b|=>\s*$""").containsMatchIn(statement)
    }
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
