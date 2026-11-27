package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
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
        "toHaveValues"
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

class PlaywrightRetry :
    PatternDetector(
        "F6",
        PLAYWRIGHT,
        """\bretries\s*:\s*[1-9]""",
        "A retry hides a flaky test. Fix the cause of the flakiness."
    )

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
    ): List<Hit> =
        Regex("""\bassert\.(?:throws|rejects)\s*\(""")
            .findAll(file.code)
            .filter { anyError(file, it.range.last) }
            .map { Hit(file.lineOf(it.range.first), MESSAGE) }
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

class NodeTestTrivialAssertion :
    PatternDetector(
        "T3",
        NODE_TEST,
        """\bassert(?:\.ok)?\s*\(\s*true\s*\)|""" +
            """\bassert\.(?:equal|strictEqual|deepEqual|deepStrictEqual)\s*\(\s*([\w.]+)\s*,\s*\1\s*\)""",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    )

class NodeSleep :
    PatternDetector(
        "I5",
        NODE,
        """\bsetTimeout\s*\((?![^(),]*\)|[^()]*,\s*0\s*\))""",
        "A fixed wait makes the test slow and flaky. Wait for the event, or use fake timers.",
        inPollingLoops = false
    )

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
