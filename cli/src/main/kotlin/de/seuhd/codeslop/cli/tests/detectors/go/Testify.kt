package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.neverNull
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.TestifyAssertions
import de.seuhd.codeslop.cli.tests.detectors.common.plainCount

private const val PROFILE = "go/testify"

internal object Testify {
    fun compared(arguments: List<IntRange>): Pair<IntRange, IntRange>? =
        arguments.takeIf { it.size >= 2 }?.let { it[0] to it[1] }

    fun errorText(
        tokens: Tokens,
        range: IntRange
    ): Boolean = tokens.render(range).endsWith(" . Error ( )")
}

/**
 * `neverfail-test`: `Error(t, err)`, which passes for any error, also through `assert.New(t)`, a suite, or the
 * `Require()` of a suite.
 */
class TestifyAnyError :
    TestifyAssertionDetector(
        "neverfail-test",
        "The test passes for any error. Check it with errors.Is or errors.As."
    ) {
    // External: https://google.github.io/styleguide/go/decisions#test-error-semantics a check for a non-nil error can
    // be sufficient
    override val severity = Severity.WARNING

    override fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean =
        call.simpleName == "Error" &&
            arguments.singleOrNull()?.let { it.size == 1 && file.tokens.word(it.first) != null } == true
}

/**
 * A detector that passes each testify assertion of a file to [matches], with its arguments after `t`. It finds the
 * assertion objects of `assert.New(t)` and the suites of the file once per file.
 */
abstract class TestifyAssertionDetector(
    final override val rule: String,
    private val message: String
) : Detector {
    final override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val objects = TestifyAssertions.Objects.of(file)
        return file.calls
            .filter { call ->
                TestifyAssertions.arguments(file, call, objects)?.let { matches(file, call, it) } == true
            }.map { DetectorIssue(it.line, message) }
            .distinct()
    }

    protected abstract fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean
}

/**
 * `sensitive-equality`: a sentinel error compared by its text, in `EqualError`, `ErrorContains`, `Equal`, or
 * `Contains`.
 */
class TestifySentinelText :
    TestifyAssertionDetector(
        "sensitive-equality",
        "The test compares a sentinel error by its text. Use require.ErrorIs."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean {
        val texts = arguments.map { Testify.errorText(file.tokens, it) }
        return when (call.simpleName) {
            "EqualError", "ErrorContains" -> texts.getOrNull(1) == true
            "Equal", "EqualValues", "Contains" -> texts.size >= 2 && texts[0] && texts[1]
            else -> false
        }
    }
}

/**
 * `overcoupled-test`: call counts of a testify mock, with `AssertNumberOfCalls` or `.On(...).Times(n)`. A count
 * of 0 checks that nothing happened, and 1 is the plain `Once`, so neither is a finding.
 */
class TestifyCallCounts :
    CallDetector(
        "overcoupled-test",
        PROFILE,
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val mocked =
            call.chain.links
                .asSequence()
                .take(call.position)
                .any { it.name == "On" }
        val count =
            when (call.simpleName) {
                "AssertNumberOfCalls" -> call.arguments.getOrNull(COUNT)
                "Times" -> call.arguments.singleOrNull().takeIf { mocked }
                else -> null
            }
        return count != null && !plainCount(file.tokens, count)
    }

    private companion object {
        // External: https://pkg.go.dev/github.com/stretchr/testify/mock#Mock.AssertNumberOfCalls the expected count is
        // the third argument, after the test and the name of the method
        const val COUNT = 2
    }
}

/**
 * `neverfail-test`: a testify assertion that cannot fail: a value compared with itself, two literals, a constant
 * condition, or a literal checked for nil.
 */
class TestifyTrivialAssertion :
    TestifyAssertionDetector(
        "neverfail-test",
        "The assertion cannot fail. Compare the result of the system under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call,
        arguments: List<IntRange>
    ): Boolean {
        val tokens = file.tokens
        val first = arguments.firstOrNull()
        val literal = first != null && Expressions.literal(tokens, first)
        return when (call.simpleName) {
            in COMPARISONS -> Testify.compared(arguments)?.let { [a, b] -> Expressions.pair(tokens, a, b) } == true
            "True", "False" -> first != null && trivial(file, first)
            "Nil" -> literal && tokens.isWord(first.first, "nil")
            "NotNil" -> first != null && tokens.neverNull(first)
            else -> false
        }
    }

    private fun trivial(
        file: SourceFile,
        condition: IntRange
    ): Boolean {
        val tokens = file.tokens
        val call = file.calls.firstOrNull { it.chain.start == condition.first && it.chain.end == condition.last }
        val arguments = call?.arguments.orEmpty()
        val same = arguments.size == 2 && Expressions.same(tokens, arguments.first(), arguments.last())
        return Expressions.trivial(tokens, condition) || (call?.name in setOf("errors.Is", "reflect.DeepEqual") && same)
    }

    private companion object {
        private val COMPARISONS =
            setOf(
                "Equal",
                "EqualValues",
                "Exactly",
                "Same",
                "ElementsMatch",
                "GreaterOrEqual",
                "LessOrEqual",
                "Subset",
                "InDelta"
            )
    }
}
