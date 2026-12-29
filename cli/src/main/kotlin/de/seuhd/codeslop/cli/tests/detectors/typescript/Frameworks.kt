package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.lang.typeArgumentsStart
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.SkipDetector
import de.seuhd.codeslop.cli.tests.SupportDetector
import de.seuhd.codeslop.cli.tests.detectors.common.ClockDetector
import de.seuhd.codeslop.cli.tests.detectors.common.plainCount

private const val VITEST = "typescript/vitest"
private const val JEST = "typescript/jest"
private const val PLAYWRIGHT = "typescript/playwright"
private const val NODE_TEST = "typescript/node-test"
private const val NODE = "typescript/node"

class VitestSkippedTest : SkippedTest(VITEST, contextPosition = 0)

class VitestThrowWithoutType : ThrowWithoutType(VITEST)

class VitestCallCounts : CallCounts(VITEST)

class VitestTrivialExpect : TrivialExpect(VITEST)

/**
 * `flaky-test`: the option `retry` on a test, a suite, or the configuration runs a failed test again, also
 * when it applies only in CI.
 */
class VitestRetry : RetryOption(VITEST, "retry")

class JestThrowWithoutType : ThrowWithoutType(JEST)

class JestCallCounts : CallCounts(JEST)

class JestTrivialExpect : TrivialExpect(JEST)

class PlaywrightTrivialExpect : TrivialExpect(PLAYWRIGHT)

class PlaywrightThrowWithoutType : ThrowWithoutType(PLAYWRIGHT)

/**
 * `flaky-test`: the option [key] with a count above 0 in its value, also in one branch only, such as
 * `process.env.CI ? 2 : 0`. A name in the value counts with the number that a `const` in the file assigns to it, such
 * as `RETRIES` in `const RETRIES = 2`.
 */
abstract class RetryOption(
    final override val profile: String,
    private val key: String
) : Detector {
    override val rule = "flaky-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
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
            }.map { DetectorIssue(tokens.line(it), "A retry hides a flaky test. Fix the cause of the flakiness.") }
    }
}

/**
 * `neverfail-test`: a test marked as skipped or todo by a method or an option, or a test that calls `t.skip()`
 * without a reason. The option `skip` or `todo` is a finding when its value is always true, as `true` or `!false` is.
 * A condition, such as `skip: process.platform !== "darwin"`, passes, and so does a string, which is the reason. The
 * runner executes a todo test, but its failure does not fail the run.
 */
class NodeTestSkippedTest : SkipDetector {
    override val rule = "neverfail-test"
    override val profile = NODE_TEST

    private val pattern = Regex("""\b(?:test|it|describe|suite)\.(?:skip|todo)\s*\(""")
    private val option = Regex("""\b(?:skip|todo)\s*:\s*(?:true|!\s*false)(?=\s*[,}])""")
    private val reason = Regex("""\b(?:skip|todo)\s*:\s*(?=["'`])""")

    override fun reasoned(file: SourceFile): List<Int> {
        val tokens = file.tokens
        val options =
            reason
                .findAll(file.code)
                .filter {
                    val literal = tokens.literals.of(tokens.indexAt(it.range.last + 1))
                    tokens.literals.text(literal).isNotBlank()
                }.map { it.range.first }
        val skips = Script.contextSkips(file, 0).filter { it.reasoned }
        return options.toList() + skips.map { tokens[it.chain.start].start }
    }

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val options = option.findAll(file.code)
        val marked = (pattern.findAll(file.code) + options).map { file.lineOf(it.range.first) }.toList()
        val skipped = Script.contextSkips(file, 0).filter { it.bare }.map { file.tokens.line(it.chain.start) }
        return (marked + skipped).distinct().sorted().map { DetectorIssue(it, "A skipped test. Fix it, or delete it.") }
    }
}

internal object NodeAssert {
    val COMPARISONS = setOf("equal", "strictEqual", "deepEqual", "deepStrictEqual")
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
 * `neverfail-test`: `assert.throws` or `assert.rejects` without a matcher, with a message in its place, or with
 * `Error`.
 */
class NodeTestAnyError :
    CallDetector(
        "neverfail-test",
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
        val error = second?.let { it.size == 1 && tokens.isWord(it.first, "Error") } == true
        return NodeAssert.method(file, call) in setOf("throws", "rejects") && call.link.calls.size == 1 &&
            (arguments.size < 2 || message || error)
    }

    private companion object {
        private val QUOTES = setOf('\'', '"', '`')
    }
}

/**
 * `neverfail-test`: a node:assert assertion that cannot fail, such as `assert.ok` on a constant or a comparison
 * of a value with itself. An expected property that reads the same property of the actual value cannot
 * fail either, also through a cast in parentheses, such as `{ host: (actual as T).host }`.
 */
class NodeTestTrivialAssertion :
    CallDetector(
        "neverfail-test",
        NODE_TEST,
        "The assertion cannot fail. Compare the result of the system under test with an independent value."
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

            in NodeAssert.COMPARISONS -> {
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
}

/**
 * `fixed-wait`: a timer that waits, such as `setTimeout(ms)` and `scheduler.wait(ms)` from `timers/promises` or a
 * function from `promisify(setTimeout)`. A `setTimeout(callback, ms)` counts if its callback only ends the wait of the
 * test, such as `resolve` of a promise or `done`. [NodeTimer] reports a timer with a callback that acts on the system
 * under test. A timer in a `Promise.race` array with another element is a deadline for an event, not a finding.
 */
class NodeSleep : Detector {
    override val rule = "fixed-wait"
    override val profile = NODE
    override val standIn get() = true

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        Timers
            .of(file)
            .filter { [_, sleep] -> sleep }
            .map { [call, _] -> DetectorIssue(call.line, MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE = "A fixed wait makes the test slow and flaky. Wait for the event, or use fake timers."
    }
}

/**
 * `fixed-wait` as a warning: a `setTimeout(callback, ms)` with a callback that acts on the system under test, such as
 * a change that the code waits for. The test then depends on the real clock, and a reviewer decides whether fake timers
 * fit.
 */
class NodeTimer : Detector {
    override val rule = "fixed-wait"
    override val profile = NODE
    override val severity = Severity.WARNING
    override val standIn get() = true

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        Timers
            .of(file)
            .filter { [_, sleep] -> !sleep }
            .map { [call, _] -> DetectorIssue(call.line, MESSAGE) }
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
        val waits = delay != null && !(delay.size == 1 && tokens[delay.first].text == "0")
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
            callback.size == 1 -> tokens.word(callback.first)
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
            before = (tokens.typeArgumentsStart(before) ?: return false) - 1
        }
        return tokens.isWord(before, "Promise") && tokens.isWord(before - 1, "new")
    }
}

/**
 * `overcoupled-test`: an assertion that compares the call count of a node:test mock function, `.mock.callCount()` or
 * `.mock.calls.length`, as `assert.equal(save.mock.callCount(), 2)` or `assert.ok(save.mock.callCount() >= 2)` does. A
 * count of 0 checks that nothing happened, and 1 may show that a repeated action causes no second call, so neither is
 * a finding.
 */
class NodeTestCallCounts :
    CallDetector(
        "overcoupled-test",
        NODE_TEST,
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val compared =
            when (NodeAssert.method(file, call)) {
                "ok" -> {
                    call.arguments
                        .firstOrNull()
                        ?.let { operands(tokens, it) }
                        .orEmpty()
                }

                in NodeAssert.COMPARISONS -> {
                    call.arguments.take(2).zipWithNext()
                }

                else -> {
                    emptyList()
                }
            }
        return compared.any { [a, b] -> counted(tokens, a, b) || counted(tokens, b, a) }
    }

    private fun operands(
        tokens: Tokens,
        condition: IntRange
    ): List<Pair<IntRange, IntRange>> =
        condition
            .filter { tokens[it].kind == Token.Kind.SYMBOL && tokens[it].text in OPERATORS }
            .map { (it - 1)..<it to (it + 1)..(Chain.at(tokens, it + 1)?.end ?: (it + 1)) }

    private fun counted(
        tokens: Tokens,
        actual: IntRange,
        count: IntRange
    ): Boolean {
        val reads = maxOf(actual.last - COUNT_TOKENS + 1, 0)..actual.last
        return tokens.render(reads) in COUNTS && !plainCount(tokens, count)
    }

    private companion object {
        const val COUNT_TOKENS = 5
        private val COUNTS = setOf("mock . callCount ( )", "mock . calls . length")
        private val OPERATORS = setOf("==", "===", ">=", ">", "<=", "<")
    }
}

class NodeClock :
    ClockDetector(
        NODE,
        """\bDate\.now\(\)|\bnew Date\(\s*\)""",
        "The test reads the clock."
    )

/**
 * `fragile-test`: a fake that reads its arguments by position, such as `args[3]` or
 * `args.slice(4)`, in a test file or in a support file that a test file imports, such as a fake command.
 */
class NodePositionalArguments :
    PatternDetector(
        "fragile-test",
        NODE,
        """\bargs(?:\[\d+\]|\.slice\(\d+)""",
        "A fake reads arguments by position. Reordering the flags fails the test.",
        Severity.WARNING
    ),
    SupportDetector

/**
 * `production-logic-in-test`: a test that writes its own golden file, snapshot, or fixture, such as
 * `writeFileSync("golden.json", actual)`.
 */
class NodeFileWrite :
    PatternDetector(
        "production-logic-in-test",
        NODE,
        """\bwrite(?:FileSync|File)\s*\([^\n]*(?i:golden|snapshot|expected|fixture)""",
        "The test writes a file. Check that it never rewrites its own golden file.",
        Severity.WARNING
    )
