package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity
import de.seuhd.codeslop.cli.tests.detectors.kotlin.plainCount

/** N6: a focused test turns off every other test of the file, also in `.only.each` and `describe.serial.only`. */
abstract class FocusedTest(
    final override val profile: String
) : Detector {
    override val rule = "N6"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tests = Script.tests(file).toSet()
        return Script
            .chains(file)
            .filter { chain ->
                val focused = Script.root(file, chain) in setOf("fit", "fdescribe") && chain.links.first().called
                focused || (chain in tests && chain.links.drop(1).any { it.name == "only" })
            }.map {
                Finding(
                    it.tokens.line(it.start),
                    "A focused test turns off every other test of the file. Remove .only."
                )
            }
    }
}

/**
 * N5: a skipped test, such as `it.skip`, `xit`, `test.skip.each`, or `test.skipIf(true)`. Playwright's conditional
 * `test.skip(condition, reason)` names its reason and passes.
 */
abstract class SkippedTest(
    final override val profile: String
) : Detector {
    override val rule = "N5"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val all = Script.tests(file).toSet()
        return Script
            .chains(file)
            .filter { chain ->
                val tests = chain in all
                val skipped = chain.links.drop(1).firstOrNull { it.name in setOf("skip", "fixme") }
                val conditional = chain.links.drop(1).firstOrNull { it.name in setOf("skipIf", "runIf") }
                when {
                    Script.root(file, chain) in setOf("xit", "xtest", "xdescribe") -> chain.links.first().called
                    !tests -> false
                    skipped != null -> !reasoned(tokens, chain, skipped)
                    conditional != null -> constant(tokens, chain, conditional)
                    else -> false
                }
            }.map { Finding(it.tokens.line(it.start), "A skipped test. Fix it, or delete it.") }
    }

    /** Whether the skip has the form `skip(condition, "reason")` with a reason that is not blank. */
    private fun reasoned(
        tokens: Tokens,
        chain: Chain,
        skip: Chain.Link
    ): Boolean {
        val arguments = chain.arguments(skip)
        val reason = arguments.lastOrNull()?.takeIf { it.count() == 1 && tokens[it.first].kind == Token.Kind.STRING }
        val condition = arguments.firstOrNull()?.takeIf { tokens[it.first].kind != Token.Kind.STRING }
        return skip.calls.size == 1 && arguments.size >= 2 && condition != null && reason != null &&
            tokens[reason.first].text.isNotBlank()
    }

    /** Whether `skipIf` always skips or `runIf` never runs. */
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

/** N9: a matcher that accepts any error: no argument, the base class `Error`, or an empty message. */
abstract class ThrowWithoutType(
    final override val profile: String
) : Detector {
    override val rule = "N9"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return Script
            .assertions(file)
            .filter { !it.negated }
            .flatMap { assertion ->
                assertion.rest.filter {
                    it.name in setOf("toThrow", "toThrowError") &&
                        it.calls.isNotEmpty()
                }
            }.filter { link ->
                val arguments = tokens.arguments(link.calls.first())
                val single = arguments.singleOrNull()?.takeIf { it.count() == 1 }?.let { tokens[it.first] }
                arguments.isEmpty() || single?.isWord("Error") == true ||
                    (single?.kind == Token.Kind.STRING && single.text.isEmpty())
            }.map {
                Finding(
                    tokens.line(it.index),
                    "The test passes for any error. Pass the expected error class or message."
                )
            }
    }
}

/** N4: `expect(x)` without a matcher checks nothing, also with `.not` alone or a matcher that is never called. */
abstract class ExpectWithoutMatcher(
    final override val profile: String
) : Detector {
    override val rule = "N4"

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
 * N3: an asynchronous assertion that nobody awaits, so its failure never reaches the test. [matchers] are the
 * asynchronous matchers of the framework, and `.resolves`, `.rejects`, and `expect.poll` are asynchronous everywhere.
 * `void` discards the promise, and so does a callback of `forEach`.
 */
abstract class AsyncWithoutAwait(
    final override val profile: String,
    private val matchers: Set<String>
) : Detector {
    override val rule = "N3"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .assertions(file)
            .filter { it.asynchronous || it.matcher in matchers }
            .filter { !Script.awaited(it.chain.tokens, it.chain.start) }
            .map { Finding(it.chain.tokens.line(it.chain.start), MESSAGE) }

    private companion object {
        const val MESSAGE =
            "The assertion is asynchronous, and nobody awaits it, so it never fails the test. Add await."
    }
}

/** I9: a snapshot that nobody reads. */
abstract class Snapshot(
    profile: String
) : PatternDetector(
        "I9",
        profile,
        """\.toMatch(?:Inline)?Snapshot\(""",
        "A snapshot that nobody reads. Assert the parts that the behavior defines.",
        Severity.CANDIDATE
    )

/**
 * I2: call counts and the order of calls. `toHaveBeenCalledTimes(0)` checks that nothing happened, and a count of 1 is
 * `toHaveBeenCalledOnce`, so neither is a finding.
 */
abstract class CallCounts(
    final override val profile: String
) : Detector {
    override val rule = "I2"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Script
            .assertions(file)
            .flatMap { assertion ->
                assertion.rest.filter {
                    it.name in
                        setOf("toHaveBeenCalledTimes", "toHaveBeenNthCalledWith")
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

/** T3: an assertion that cannot fail: a value compared with itself, or a literal checked against a literal. */
abstract class TrivialExpect(
    final override val profile: String
) : Detector {
    override val rule = "T3"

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
        val compares = matcher?.name in setOf("toBe", "toEqual", "toStrictEqual") && expected.size == 1
        return actual != null && matcher != null &&
            (
                (compares && Expressions.pair(tokens, actual, expected.single())) ||
                    (Expressions.literal(tokens, actual) && expected.all { Expressions.literal(tokens, it) })
            )
    }

    private companion object {
        const val MESSAGE =
            "The assertion cannot fail. Compare the result of the code under test with an independent value."
    }
}

/** N11: a weak assertion where the exact value is known. */
abstract class WeakExpect(
    profile: String
) : PatternDetector(
        "N11",
        profile,
        """\.(?:toBeTruthy|toBeDefined)\(\s*\)""",
        "A weak assertion. Assert the exact value if it is known.",
        Severity.CANDIDATE
    )
