package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.common.plainCount

/**
 * `focused-test`: a focused test, such as `it.only`, `fit`, `.only.each`, or `describe.serial.only`, turns off every
 * other test in the file.
 */
abstract class FocusedTest(
    final override val profile: String
) : Detector {
    override val rule = "focused-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .chains(file)
            .filter { chain ->
                val focused = Script.root(file, chain) in setOf("fit", "fdescribe") && chain.links.first().called
                focused || (
                    Script.isTest(file, chain) &&
                        chain.links
                            .asSequence()
                            .drop(1)
                            .any { it.name == "only" }
                )
            }.map {
                Finding(
                    it.tokens.line(it.start),
                    "A focused test turns off every other test in the file. Remove .only."
                )
            }
}

/**
 * `skip-without-reason`: a skipped test, such as `it.skip`, `xit`, `test.skip.each`, or `test.skipIf(true)`.
 * The conditional Playwright `test.skip(condition, reason)` gives its reason and passes. [contextPosition] is the
 * position of the test context among the parameters of the test callback, and a context skip without a reason, such as
 * `ctx.skip()`, is a finding too.
 */
abstract class SkippedTest(
    final override val profile: String,
    private val contextPosition: Int?
) : Detector {
    override val rule = "skip-without-reason"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val skips = contextPosition?.let { Script.contextSkips(file, it) }.orEmpty()
        return (
            Script
                .chains(file)
                .filter { chain -> skipped(file, chain) } + skips
        ).map { Finding(it.tokens.line(it.start), "A skipped test. Fix it, or delete it.") }
            .distinct()
    }

    private fun skipped(
        file: SourceFile,
        chain: Chain
    ): Boolean {
        val tokens = file.tokens
        val tests = Script.isTest(file, chain)
        val skipped = chain.links.drop(1).firstOrNull { it.name in setOf("skip", "fixme") }
        val conditional = chain.links.drop(1).firstOrNull { it.name in setOf("skipIf", "runIf") }
        return when {
            Script.root(file, chain) in setOf("xit", "xtest", "xdescribe") -> chain.links.first().called
            !tests -> false
            skipped != null -> !reasoned(tokens, chain, skipped)
            conditional != null -> constant(tokens, chain, conditional)
            else -> false
        }
    }

    private fun reasoned(
        tokens: Tokens,
        chain: Chain,
        skip: Chain.Link
    ): Boolean {
        val arguments = chain.arguments(skip)
        val reason = arguments.lastOrNull()?.takeIf { it in tokens.literals }
        val condition = arguments.firstOrNull()?.takeIf { tokens[it.first].kind != Token.Kind.STRING }
        return skip.calls.size == 1 && arguments.size >= 2 && condition != null && reason != null &&
            tokens.literals.text(reason).isNotBlank()
    }

    private fun constant(
        tokens: Tokens,
        chain: Chain,
        conditional: Chain.Link
    ): Boolean {
        val condition = chain.arguments(conditional).firstOrNull() ?: return false
        val skips = Script.constantlyTrue(tokens, condition)
        return Expressions.literal(tokens, condition) && (if (conditional.name == "skipIf") skips else !skips)
    }
}

/**
 * `broad-expected-failure`: a `toThrow` or `toThrowError` matcher that accepts any error, with no argument, the base
 * class `Error`, an empty message, or the regular expression `.*`. A rejection checked only with
 * `toBeInstanceOf(Error)` counts too.
 */
abstract class ThrowWithoutType(
    final override val profile: String
) : Detector {
    override val rule = "broad-expected-failure"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Script
            .assertions(file)
            .filter { !it.negated }
            .flatMap { assertion ->
                val rejected = assertion.rest.any { it.name == "rejects" }
                assertion.rest.filter {
                    (it.name in setOf("toThrow", "toThrowError") || (rejected && it.name == "toBeInstanceOf")) &&
                        it.calls.isNotEmpty()
                }
            }.filter { link ->
                val arguments = tokens.arguments(link.calls.first())
                val single = arguments.singleOrNull()?.takeIf { it.count() == 1 }?.let { tokens[it.first] }
                val any = single?.kind == Token.Kind.STRING && file.code[single.start] == '/' && single.text in ANY
                val broad = single?.isWord("Error") == true || any
                (arguments.isEmpty() && link.name != "toBeInstanceOf") || broad ||
                    (single?.kind == Token.Kind.STRING && single.text.isEmpty())
            }.map {
                Finding(
                    tokens.line(it.index),
                    "The test passes for any error. Pass the expected error class or message."
                )
            }
    }

    private companion object {
        private val ANY = setOf(".*", "^.*", ".*$", "^.*$", "(.*)", "[\\s\\S]*")
    }
}

/**
 * `assertion-without-check`: `expect(x)` without a matcher checks nothing, also with `.not` alone or a matcher that is
 * never called.
 */
abstract class ExpectWithoutMatcher(
    final override val profile: String
) : Detector {
    override val rule = "assertion-without-check"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .assertions(file)
            .filter { it.matchers.isEmpty() }
            .map {
                Finding(
                    it.chain.tokens.line(it.chain.start),
                    "expect without a matcher checks nothing. Add a matcher."
                )
            }
}

/**
 * `assertion-not-awaited`: an asynchronous assertion that the test does not await, so its failure never reaches the
 * test. [matchers] are the asynchronous matchers of the framework, and `.resolves`, `.rejects`, and `expect.poll` are
 * asynchronous in every framework. `void` discards the promise, and so does a `forEach` callback or a `map` callback
 * with an unused result. An unawaited async function that runs at once also loses the failures of its assertions, and
 * with [steps], so does an unawaited Playwright `test.step`.
 */
abstract class AsyncWithoutAwait(
    final override val profile: String,
    private val matchers: Set<String>,
    private val steps: Boolean = false
) : Detector {
    override val rule = "assertion-not-awaited"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val assertions =
            Script
                .assertions(file)
                .filter { it.asynchronous || it.matcher in matchers }
                .filter { !Script.awaited(tokens, it.chain.start) }
                .map { it.chain.start }
        val unawaitedSteps =
            if (steps) {
                Script.tests(file).filter { step(file, it) && !Script.awaited(tokens, it.start) }.map { it.start }
            } else {
                emptyList()
            }
        val asserting = Script.assertions(file).map { it.chain.start }
        val functions =
            tokens.indices.filter { open ->
                immediate(tokens, open) && asserting.any { it in tokens.inside(open) }
            }
        return buildList {
            addAll(assertions)
            addAll(unawaitedSteps)
            addAll(functions)
        }.map { Finding(tokens.line(it), MESSAGE) }
            .distinct()
            .sortedBy { it.line }
    }

    private fun step(
        file: SourceFile,
        chain: Chain
    ): Boolean {
        val step = chain.links.getOrNull(1)
        return Script.root(file, chain) == "test" && step?.name == "step" && step.called
    }

    private fun immediate(
        tokens: Tokens,
        open: Int
    ): Boolean {
        val close = tokens.partner(open)
        val async = tokens.isSymbol(open, "(") && tokens.isWord(open + 1, "async") && close != NO_PARTNER
        return async && tokens.isSymbol(close + 1, "(") && !Script.used(tokens, open)
    }

    private companion object {
        const val NO_PARTNER = -1
        const val MESSAGE =
            "The assertion is asynchronous and not awaited, so it never fails the test. Add await."
    }
}

/** `unread-large-snapshot`: a snapshot that nobody reads. */
abstract class Snapshot(
    profile: String
) : PatternDetector(
        "unread-large-snapshot",
        profile,
        """\.toMatch(?:Inline)?Snapshot\(""",
        "A snapshot that nobody reads. Assert the parts that the behavior defines.",
        Severity.CANDIDATE
    )

/**
 * `checks-calls-not-outcome`: a check of call counts or call order, such as `toHaveBeenCalledTimes(2)`,
 * `toHaveBeenNthCalledWith`, or `.mock.calls.length` compared with `toBe`. `toHaveBeenCalledTimes(0)` checks that
 * nothing happened, and a count of 1 equals `toHaveBeenCalledOnce`, so neither is a finding.
 */
abstract class CallCounts(
    final override val profile: String
) : Detector {
    override val rule = "checks-calls-not-outcome"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .assertions(file)
            .flatMap { assertion ->
                val actual = assertion.chain.arguments(assertion.chain.links[assertion.entry]).firstOrNull()
                val counted = actual != null && file.tokens.render(actual).endsWith(". mock . calls . length")
                assertion.rest.filter {
                    it.name in setOf("toHaveBeenCalledTimes", "toHaveBeenNthCalledWith") ||
                        (counted && it.name in setOf("toBe", "toEqual", "toStrictEqual"))
                }
            }.filter { link ->
                val count = link.calls.firstOrNull()?.let { file.tokens.arguments(it).singleOrNull() }
                link.name == "toHaveBeenNthCalledWith" || !plainCount(file.tokens, count)
            }.map {
                Finding(
                    file.tokens.line(it.index),
                    "Call counts break on a refactoring that keeps the behavior. Assert the outcome."
                )
            }
}

/**
 * `always-passing-test`: an assertion that cannot fail: a value compared with itself, or a literal checked against a
 * literal.
 */
abstract class TrivialExpect(
    final override val profile: String
) : Detector {
    override val rule = "always-passing-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .assertions(file)
            .filter { !it.negated && trivial(file.tokens, it) }
            .map { Finding(it.chain.tokens.line(it.chain.start), MESSAGE) }

    private fun trivial(
        tokens: Tokens,
        assertion: Script.Assertion
    ): Boolean {
        val actual = assertion.chain.arguments(assertion.chain.links[assertion.entry]).firstOrNull()
        val matcher = assertion.matchers.firstOrNull { it.called }
        val expected =
            matcher
                ?.calls
                ?.firstOrNull()
                ?.let { tokens.arguments(it) }
                .orEmpty()
        val compares = matcher?.name in setOf("toBe", "toEqual", "toStrictEqual", "toMatchObject") && expected.size == 1
        return actual != null && matcher != null &&
            (
                (compares && Expressions.pair(tokens, actual, expected.single())) ||
                    (Expressions.constant(tokens, actual) && expected.all { Expressions.constant(tokens, it) })
            )
    }

    private companion object {
        const val MESSAGE =
            "The assertion cannot fail. Compare the result of the code under test with an independent value."
    }
}

/** `weak-assertion-of-known-value`: a weak assertion where the exact value is known. */
abstract class WeakExpect(
    profile: String
) : PatternDetector(
        "weak-assertion-of-known-value",
        profile,
        """\.(?:toBeTruthy|toBeDefined)\(\s*\)""",
        "A weak assertion. Assert the exact value if it is known.",
        Severity.CANDIDATE
    )
