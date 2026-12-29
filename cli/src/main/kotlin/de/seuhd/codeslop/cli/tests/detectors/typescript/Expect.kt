package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.SkipDetector
import de.seuhd.codeslop.cli.tests.detectors.common.plainCount

/**
 * `neverfail-test`: a skipped test, such as `it.skip`, `xit`, `test.skip.each`, or `test.skipIf(true)`.
 * The conditional Playwright `test.skip(condition, reason)` gives its reason and passes. [contextPosition] is the
 * position of the test context among the parameters of the test callback, and a context skip without a reason, such as
 * `ctx.skip()`, is a finding too.
 */
abstract class SkippedTest(
    final override val profile: String,
    private val contextPosition: Int?
) : SkipDetector {
    override val rule = "neverfail-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val skips = contextSkips(file).filter { it.bare }.map { it.chain }
        return (
            Script
                .chains(file)
                .filter { chain -> skipped(file, chain) } + skips
        ).map { DetectorIssue(it.tokens.line(it.start), "A skipped test. Fix it, or delete it.") }
            .distinct()
    }

    override fun reasoned(file: SourceFile): List<Int> {
        val skips = contextSkips(file).filter { it.reasoned }.map { it.chain }
        val tests = Script.tests(file).filter { test -> skip(test)?.let { reasoned(file.tokens, test, it) } == true }
        return (tests + skips).map { file.tokens[it.start].start }
    }

    private fun contextSkips(file: SourceFile): List<Script.ContextSkip> =
        contextPosition?.let { Script.contextSkips(file, it) }.orEmpty()

    private fun skip(chain: Chain): Chain.Link? = chain.links.drop(1).firstOrNull { it.name in setOf("skip", "fixme") }

    private fun skipped(
        file: SourceFile,
        chain: Chain
    ): Boolean {
        val tokens = file.tokens
        val tests = Script.isTest(file, chain)
        val skipped = skip(chain)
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
 * `neverfail-test`: a `toThrow` or `toThrowError` matcher that accepts any error, with no argument, the base
 * class `Error`, an empty message, or the regular expression `.*`. A rejection checked only with
 * `toBeInstanceOf(Error)` counts too.
 */
abstract class ThrowWithoutType(
    final override val profile: String
) : Detector {
    override val rule = "neverfail-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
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
                val single = arguments.singleOrNull()?.takeIf { it.size == 1 }?.let { tokens[it.first] }
                val any = single?.kind == Token.Kind.STRING && file.code[single.start] == '/' && single.text in ANY
                val broad = single?.isWord("Error") == true || any
                (arguments.isEmpty() && link.name != "toBeInstanceOf") || broad ||
                    (single?.kind == Token.Kind.STRING && single.text.isEmpty())
            }.map {
                DetectorIssue(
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
 * `overcoupled-test`: a check of call counts or call order, such as `toHaveBeenCalledTimes(2)`,
 * `toHaveBeenNthCalledWith`, or `.mock.calls.length` compared with `toBe`. `toHaveBeenCalledTimes(0)` checks that
 * nothing happened, and a count of 1 equals `toHaveBeenCalledOnce`, so neither is a finding.
 */
abstract class CallCounts(
    final override val profile: String
) : Detector {
    override val rule = "overcoupled-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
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
                DetectorIssue(
                    file.tokens.line(it.index),
                    "Call counts break on a refactoring that keeps the behavior. Assert the outcome."
                )
            }
}

/**
 * `neverfail-test`: an assertion that cannot fail: a value compared with itself, or a literal checked against a
 * literal.
 */
abstract class TrivialExpect(
    final override val profile: String
) : Detector {
    override val rule = "neverfail-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        Script
            .assertions(file)
            .filter { !it.negated && trivial(file.tokens, it) }
            .map { DetectorIssue(it.chain.tokens.line(it.chain.start), MESSAGE) }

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
            "The assertion cannot fail. Compare the result of the system under test with an independent value."
    }
}
