package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.kotlin.plainCount

private const val PROFILE = "go/testify"

/** The calls of the packages `assert` and `require` of testify, under any import name. */
internal object Testify {
    private val PACKAGES = setOf("github.com/stretchr/testify/assert", "github.com/stretchr/testify/require")
    private val NAMES = setOf("assert", "require")

    fun assertion(
        file: SourceFile,
        call: Call
    ): Boolean {
        val root =
            call.chain.links
                .first()
                .name
        return call.position == 1 &&
            (file.imports.resolve(root) in PACKAGES || (!file.imports.binds(root) && root in NAMES))
    }

    /** The expected and the actual value of an assertion such as `Equal(t, expected, actual)`, or null. */
    fun compared(arguments: List<IntRange>): Pair<IntRange, IntRange>? =
        arguments.drop(1).takeIf { it.size >= 2 }?.let { it[0] to it[1] }

    /** Whether the expression in [range] ends with a call of `Error()`, such as `ErrNotFound.Error()`. */
    fun errorText(
        tokens: Tokens,
        range: IntRange
    ): Boolean = tokens.render(range).endsWith(" . Error ( )")
}

/** N9: any error passes. */
class TestifyAnyError :
    PatternDetector(
        "N9",
        PROFILE,
        """\b(?:require|assert)\.Error\(\s*t\s*,\s*\w+\s*\)""",
        "The test passes for any error. Check it with errors.Is or errors.As.",
        Severity.CANDIDATE
    )

/** I1c: a sentinel error compared by its text, in `EqualError`, `ErrorContains`, `Equal`, or `Contains`. */
class TestifySentinelText :
    CallDetector("I1c", PROFILE, "The test compares a sentinel error by its text. Use require.ErrorIs.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val texts = call.arguments.drop(1).map { Testify.errorText(file.tokens, it) }
        return Testify.assertion(file, call) &&
            when (call.simpleName) {
                "EqualError", "ErrorContains" -> texts.getOrNull(1) == true
                "Equal", "EqualValues", "Contains" -> texts.size >= 2 && texts[0] && texts[1]
                else -> false
            }
    }
}

/**
 * I2: call counts of a testify mock, with `AssertNumberOfCalls` or `.On(...).Times(n)`. A count of 0 checks that
 * nothing happened, and 1 is the plain `Once`, so neither is a finding.
 */
class TestifyCallCounts :
    CallDetector("I2", PROFILE, "Call counts break on a refactoring that keeps the behavior. Assert the outcome.") {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val mocked =
            call.chain.links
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
        /** The position of the count in `AssertNumberOfCalls(t, method, count)`. */
        const val COUNT = 2
    }
}

/** T3: a testify assertion that cannot fail: a value compared with itself, or a constant condition. */
class TestifyTrivialAssertion :
    CallDetector(
        "T3",
        PROFILE,
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val compared = Testify.compared(call.arguments)
        return Testify.assertion(file, call) &&
            when (call.simpleName) {
                in COMPARISONS -> {
                    compared?.let { (expected, actual) -> Expressions.pair(file.tokens, expected, actual) } ==
                        true
                }

                "True", "False" -> {
                    call.arguments.getOrNull(1)?.let { trivial(file, it) } == true
                }

                else -> {
                    false
                }
            }
    }

    /** Whether [condition] is constant, compares a value with itself, or calls `errors.Is` on the same error twice. */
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
        private val COMPARISONS = setOf("Equal", "EqualValues", "Exactly", "Same")
    }
}
