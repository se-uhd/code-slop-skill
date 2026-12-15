package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SupportDetector
import de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector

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

/**
 * `retry-hides-flaky-test`: the option `retry` on a test, a suite, or the configuration runs a failed test again, also
 * when it applies only in CI.
 */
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
    PatternDetector(
        "retry-hides-flaky-test",
        JEST,
        """\bjest\.retryTimes\s*\(""",
        "A retry hides a flaky test. Fix the cause."
    )

class PlaywrightFocusedTest : FocusedTest(PLAYWRIGHT)

class PlaywrightSkippedTest : SkippedTest(PLAYWRIGHT, contextPosition = 1)

class PlaywrightExpectWithoutMatcher : ExpectWithoutMatcher(PLAYWRIGHT)

class PlaywrightAsyncWithoutAwait : AsyncWithoutAwait(PLAYWRIGHT, PLAYWRIGHT_MATCHERS, steps = true)

class PlaywrightTrivialExpect : TrivialExpect(PLAYWRIGHT)

class PlaywrightThrowWithoutType : ThrowWithoutType(PLAYWRIGHT)

/**
 * `retry-hides-flaky-test`: `retries` above 0, also only in CI, such as `retries: process.env.CI ? 2 : 0` in the
 * Playwright template.
 */
class PlaywrightRetry : RetryOption(PLAYWRIGHT, "retries")

/**
 * `retry-hides-flaky-test`: the option [key] with a count above 0 in its value, also in one branch only, such as
 * `process.env.CI ? 2 : 0`. A name in the value counts with the number that a `const` in the file assigns to it, such
 * as `RETRIES` in `const RETRIES = 2`.
 */
abstract class RetryOption(
    final override val profile: String,
    private val key: String
) : Detector {
    override val rule = "retry-hides-flaky-test"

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

/** `fixed-sleep`: `waitForTimeout`, which waits a fixed time where a web-first assertion waits for the page. */
class PlaywrightSleep :
    CallDetector(
        "fixed-sleep",
        PLAYWRIGHT,
        "A fixed wait makes the test slow and flaky. Wait for the element or the response."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean = call.simpleName == "waitForTimeout" && !file.loops.polling(file.tokens[call.link.index].start)
}

/**
 * `focused-test` in node:test, which marks a focused test with the method `only`, such as `test.only(...)`, or the
 * option `only: true`.
 */
class NodeTestFocusedTest :
    PatternDetector(
        "focused-test",
        NODE_TEST,
        """\b(?:test|it|describe|suite)\.only\s*\(|\bonly\s*:\s*true""",
        "A focused test turns off the other tests under --test-only. Remove it."
    )

/**
 * `skip-without-reason`: a test marked as skipped or todo by a method or an option, or a test that calls `t.skip()`
 * without a reason. Only a string gives a reason, so the option `skip` or `todo` is a finding when its value is `true`,
 * a comparison, or a negation, such as `skip: process.platform !== "darwin"`.
 */
class NodeTestSkippedTest : Detector {
    override val rule = "skip-without-reason"
    override val profile = NODE_TEST

    private val pattern = Regex("""\b(?:test|it|describe|suite)\.(?:skip|todo)\s*\(""")
    private val option = Regex("""\b(?:skip|todo)\s*:\s*([^,}\n]+)""")
    private val condition = Regex("""^(?:true\b|!(?!=)|[^?|&]*?(?:[=!]==?|[<>]=?))""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val options =
            option.findAll(file.code).filter { match ->
                val value = match.groupValues[1].trim()
                condition.containsMatchIn(value) && "&&" !in value && "||" !in value && "?" !in value
            }
        val marked = (pattern.findAll(file.code) + options).map { file.lineOf(it.range.first) }.toList()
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

/**
 * `broad-expected-failure`: `assert.throws` or `assert.rejects` without a matcher, with a message in its place, or with
 * `Error`.
 */
class NodeTestAnyError :
    CallDetector(
        "broad-expected-failure",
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

/**
 * `always-passing-test`: a node:assert assertion that cannot fail, such as `assert.ok` on a constant or a comparison
 * of a value with itself. An expected property that reads the same property of the actual value cannot
 * fail either, also through a cast in parentheses, such as `{ host: (actual as T).host }`.
 */
class NodeTestTrivialAssertion :
    CallDetector(
        "always-passing-test",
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
            "ok" -> {
                arguments.firstOrNull()?.let { Expressions.constant(tokens, it) } == true
            }

            in COMPARISONS -> {
                arguments.size >= 2 &&
                    (Expressions.pair(tokens, arguments[0], arguments[1]) || reads(tokens, arguments[0], arguments[1]))
            }

            else -> {
                false
            }
        }
    }

    private fun reads(
        tokens: Tokens,
        actual: IntRange,
        expected: IntRange
    ): Boolean {
        val literal = tokens.isSymbol(expected.first, "{") && tokens.partner(expected.first) == expected.last
        return literal &&
            tokens.arguments(expected.first).any { property ->
                val name = tokens.getOrNull(property.first)?.takeIf { tokens.isSymbol(property.first + 1, ":") }?.text
                val value = (property.first + 2)..property.last
                name != null && !value.isEmpty() && reads(tokens, actual, value, name)
            }
    }

    private fun reads(
        tokens: Tokens,
        actual: IntRange,
        value: IntRange,
        name: String
    ): Boolean {
        val member = tokens.isSymbol(value.last - 1, ".") && tokens.isWord(value.last, name)
        val receiver = if (member) value.first..(value.last - 2) else IntRange.EMPTY
        val inner =
            if (tokens.isSymbol(receiver.first, "(") && tokens.partner(receiver.first) == receiver.last) {
                val cast = (receiver.first + 1 until receiver.last).firstOrNull { tokens.isWord(it, "as") }
                (receiver.first + 1) until (cast ?: receiver.last)
            } else {
                receiver
            }
        return member && !inner.isEmpty() && tokens.render(inner) == tokens.render(actual)
    }

    private companion object {
        private val COMPARISONS = setOf("equal", "strictEqual", "deepEqual", "deepStrictEqual")
    }
}

/**
 * `fixed-sleep`: a timer that waits, such as `setTimeout(ms)` and `scheduler.wait(ms)` from `timers/promises` or a
 * function from `promisify(setTimeout)`. A `setTimeout(callback, ms)` counts if its callback only ends the wait of the
 * test, such as `resolve` of a promise or `done`. [NodeTimer] reports a timer with a callback that acts on the code
 * under test. A timer in a `Promise.race` array with another element is a deadline for an event, not a finding.
 */
class NodeSleep : Detector {
    override val rule = "fixed-sleep"
    override val profile = NODE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Timers
            .of(file)
            .filter { (_, sleep) -> sleep }
            .map { (call, _) -> Finding(call.line, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE = "A fixed wait makes the test slow and flaky. Wait for the event, or use fake timers."
    }
}

/**
 * `fixed-sleep` as a candidate: a `setTimeout(callback, ms)` with a callback that acts on the code under test, such as
 * a change that the code waits for. The test then depends on the real clock, and a reviewer decides whether fake timers
 * fit.
 */
class NodeTimer : Detector {
    override val rule = "fixed-sleep"
    override val profile = NODE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Timers
            .of(file)
            .filter { (_, sleep) -> !sleep }
            .map { (call, _) -> Finding(call.line, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "A timer on the real clock triggers what the test waits for. Use fake timers if the order is the point."
    }
}

internal object Timers {
    private val SLEEPS = setOf("timers/promises.setTimeout", "timers/promises.scheduler.wait")
    private val PROMISIFY = setOf("util.promisify", "util.default.promisify")
    private val GLOBALS = setOf("globalThis", "global", "window")
    private const val PROMISE_TYPE_TOKENS = 8
    private const val RACE = "Promise.race"

    fun of(file: SourceFile): List<Pair<Call, Boolean>> {
        val promisified = promisified(file)
        val raced = raced(file)
        return file.calls
            .filter { call -> call.link.index !in raced }
            .mapNotNull { call -> fixed(file, call, promisified)?.let { call to it } }
    }

    private fun raced(file: SourceFile): Set<Int> {
        val tokens = file.tokens
        return file.calls
            .asSequence()
            .filter { it.name == RACE }
            .mapNotNull { it.arguments.singleOrNull() }
            .filter { tokens.isSymbol(it.first, "[") && tokens.partner(it.first) == it.last }
            .map { tokens.arguments(it.first) }
            .filter { it.size > 1 }
            .flatten()
            .flatten()
            .toSet()
    }

    private fun promisified(file: SourceFile): Set<String> {
        val tokens = file.tokens
        return file.calls
            .filter { it.name in PROMISIFY && it.arguments.singleOrNull()?.let(tokens::render) == "setTimeout" }
            .mapNotNull { call ->
                tokens.word(call.chain.start - 2)?.takeIf { tokens.isSymbol(call.chain.start - 1, "=") }
            }.toSet()
    }

    private fun fixed(
        file: SourceFile,
        call: Call,
        promisified: Set<String>
    ): Boolean? {
        val tokens = file.tokens
        val sleep = call.name in SLEEPS || (call.position == 0 && call.simpleName in promisified)
        val timer = !sleep && call.simpleName == "setTimeout" && global(call)
        val delay = call.arguments.getOrNull(if (timer) 1 else 0)
        val waits = delay != null && !(delay.count() == 1 && tokens[delay.first].text == "0")
        val active = (sleep || timer) && waits && !file.loops.polling(tokens[call.link.index].start)
        return when {
            !active -> null
            sleep -> true
            else -> callee(tokens, call.arguments.first()) in resolvers(tokens, call.link.index)
        }
    }

    private fun global(call: Call): Boolean =
        call.position == 0 || (call.position == 1 && call.chain.links[0].name in GLOBALS)

    private fun callee(
        tokens: Tokens,
        callback: IntRange
    ): String? {
        val arrow = callback.firstOrNull { tokens.isSymbol(it, "=>") }
        val body = arrow?.let { body(tokens, (it + 1)..callback.last) }
        return when {
            callback.count() == 1 -> tokens.word(callback.first)
            body == null || body.isEmpty() -> null
            else -> tokens.word(body.first)?.takeIf { called(tokens, body) }
        }
    }

    private fun called(
        tokens: Tokens,
        body: IntRange
    ): Boolean = tokens.isSymbol(body.first + 1, "(") && tokens.partner(body.first + 1) == body.last

    private fun body(
        tokens: Tokens,
        range: IntRange
    ): IntRange {
        val block = tokens.isSymbol(range.first, "{") && tokens.partner(range.first) == range.last
        val inner = if (block) tokens.inside(range.first) else range
        return if (!inner.isEmpty() && tokens.isSymbol(inner.last, ";")) inner.first until inner.last else inner
    }

    private fun resolvers(
        tokens: Tokens,
        index: Int
    ): Set<String> =
        tokens
            .enclosings(index)
            .filter { tokens.isSymbol(it, "(") }
            .flatMap { open ->
                val functions = tokens.arguments(open).filter { index in it }.map { Script.parameters(tokens, it) }
                val executor = if (executor(tokens, open)) functions.firstOrNull()?.firstOrNull() else null
                functions.flatten().filter { it == "done" } + listOfNotNull(executor)
            }.filterNotNull()
            .toSet()

    private fun executor(
        tokens: Tokens,
        open: Int
    ): Boolean {
        var before = open - 1
        if (tokens.isSymbol(before, ">")) {
            before = (before - 1 downTo maxOf(0, before - PROMISE_TYPE_TOKENS))
                .firstOrNull { tokens.isSymbol(it, "<") }
                ?.minus(1) ?: return false
        }
        return tokens.isWord(before, "Promise") && tokens.isWord(before - 1, "new")
    }
}

/** `checks-calls-not-outcome`: the call count of a node:test mock function. */
class NodeTestCallCounts :
    PatternDetector(
        "checks-calls-not-outcome",
        NODE_TEST,
        """\.mock\.callCount\s*\(\s*\)|\.mock\.calls\.length\b""",
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome.",
        Severity.CANDIDATE
    )

/**
 * `assertion-not-awaited`: `assert.rejects` or `assert.doesNotReject` returns a promise, which fails the test only when
 * it is awaited.
 */
class NodeTestAsyncWithoutAwait :
    CallDetector(
        "assertion-not-awaited",
        NODE_TEST,
        "The assertion is asynchronous and not awaited, so it never fails the test. Add await."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean =
        NodeAssert.method(file, call) in setOf("rejects", "doesNotReject") &&
            !Script.awaited(file.tokens, call.chain.start)
}

class NodeClock :
    ClockDetector(
        NODE,
        """\bDate\.now\(\)|\bnew Date\(\s*\)""",
        "The test reads the clock."
    )

/**
 * `double-reads-arguments-by-position`: a fake that reads its arguments by position, such as `args[3]` or
 * `args.slice(4)`, in a test file or in a support file that a test file imports, such as a fake command.
 */
class NodePositionalArguments :
    PatternDetector(
        "double-reads-arguments-by-position",
        NODE,
        """\bargs(?:\[\d+\]|\.slice\(\d+)""",
        "A fake reads arguments by position, so reordering the flags fails the test.",
        Severity.CANDIDATE
    ),
    SupportDetector

class NodeFileWrite :
    PatternDetector(
        "rewrites-own-expected-output",
        NODE,
        """\bwrite(?:FileSync|File)\s*\([^\n]*(?i:golden|snapshot|expected|fixture)""",
        "The test writes a file. Check that it never rewrites its own golden file.",
        Severity.CANDIDATE
    )
