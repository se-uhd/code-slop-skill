package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.neverNull
import de.seuhd.codeslop.cli.lang.size
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.SkipDetector

private const val PROFILE = "kotlin/junit5"
private val JUNIT = arrayOf("org.junit.", "kotlin.test.")

/**
 * `neverfail-test`: a disabled test without a reason, as a suppression comment requires. A
 * test that always skips itself without such a reason also counts, such as `assumeTrue(false)`, `Assumptions.abort()`,
 * or `throw TestAbortedException()`.
 */
class Junit5DisabledWithoutReason : SkipDetector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        val disabled =
            annotations(file)
                .filter { !reasoned(tokens, it) }
                .map { DetectorIssue(tokens.line(it.at), MESSAGE) }
        val skips =
            calls(file)
                .filter { !reasoned(tokens, it) && always(tokens, it) }
                .map { DetectorIssue(it.line, SKIP) }
        return (disabled + skips).distinct().sortedBy { it.line }
    }

    override fun reasoned(file: SourceFile): List<Int> {
        val tokens = file.tokens
        return annotations(file).filter { reasoned(tokens, it) }.map { tokens[it.at].start } +
            calls(file).filter { reasoned(tokens, it) }.map { it.offset }
    }

    private fun annotations(file: SourceFile): List<Annotation> =
        Kotlin.annotations(file).filter { it.of(setOf("Disabled", "Ignore"), *JUNIT) }

    private fun calls(file: SourceFile): List<Call> =
        file.calls.filter { call ->
            call.simpleName in SKIPS &&
                (call.name.startsWith("org.junit.") || call.name.startsWith("Assumptions.") || aborted(call))
        }

    private fun aborted(call: Call): Boolean = call.simpleName == ABORTED

    private fun reasoned(
        tokens: Tokens,
        annotation: Annotation
    ): Boolean = Reasons.given(annotation.arguments?.let { Kotlin.reason(tokens, it) })

    private fun reasoned(
        tokens: Tokens,
        call: Call
    ): Boolean {
        val reason = call.arguments.drop(if (call.simpleName == "abort" || aborted(call)) 0 else 1)
        return Reasons.given(reason.joinToString(" ") { range -> stringsOf(tokens, range) })
    }

    private fun always(
        tokens: Tokens,
        call: Call
    ): Boolean {
        val constant =
            call.arguments
                .firstOrNull()
                ?.takeIf { it.size == 1 }
                ?.let { tokens[it.first].text }
        return when (call.simpleName) {
            "assumeTrue" -> constant == "false"
            "assumeFalse" -> constant == "true"
            ABORTED -> tokens.isWord(call.chain.start - 1, "throw")
            else -> true
        }
    }

    private fun stringsOf(
        tokens: Tokens,
        range: IntRange
    ): String = tokens.literals.among(range).joinToString(" ") { tokens.literals.text(it) }

    private companion object {
        const val ABORTED = "TestAbortedException"
        private val SKIPS = setOf("assumeTrue", "assumeFalse", "abort", ABORTED)
        const val MESSAGE =
            "A disabled test without a reason. Name the reason and the issue of the issue tracker in " +
                "@Disabled(\"...\"), or delete the test."
        const val SKIP = "The test always skips itself without a reason. Fix it, or disable it with a reason."
    }
}

/** `neverfail-test`: a catch that also swallows the AssertionError of a failed assertion. */
class Junit5CatchesAssertionError : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "catch") && tokens.isSymbol(it + 1, "(") }
            .filter { catch ->
                val inside = tokens.inside(catch + 1)
                val type = inside.firstOrNull { tokens.isSymbol(it, ":") }?.let { (it + 1)..inside.last }
                type != null &&
                    Expressions
                        .simpleType(file.imports.resolve(tokens.render(type).replace(" ", "")))
                        .let { it in CAUGHT || it.substringAfterLast('.') == "AssertionFailedError" }
            }.map { DetectorIssue(tokens.line(it), MESSAGE) }
    }

    private companion object {
        private val CAUGHT = setOf("Throwable", "AssertionError", "Error", "AssertionFailedError")
        const val MESSAGE =
            "The catch also swallows the AssertionError of a failed assertion. " +
                "Catch the exception that the code throws."
    }
}

/**
 * `neverfail-test`: an expected exception so broad that the test passes for the wrong failure. `assertFails`
 * counts, and so does `runCatching { }.isFailure` in `assertTrue`, which holds for any throwable.
 */
class Junit5BroadException :
    CallDetector(
        "neverfail-test",
        PROFILE,
        "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val argument = call.arguments.firstOrNull()
        val condition = argument?.let { Kotlin.value(tokens, it) }
        val chain = condition?.let { Chain.at(tokens, it.first) }
        val outcome = if (call.simpleName == "assertTrue") "isFailure" else "isSuccess"
        val caught =
            call.simpleName in setOf("assertTrue", "assertFalse") && chain?.name == "runCatching.$outcome" &&
                chain.links.first().called && chain.end == condition.last
        if (call.simpleName !in setOf("assertThrows", "assertFailsWith")) {
            return call.simpleName == "assertFails" || caught
        }
        val type = call.link.typeArguments ?: argument?.let { Expressions.classLiteral(tokens, it) }
        return type != null && Expressions.broad(tokens, type)
    }
}

/** `neverfail-test`: an assertion that cannot fail. */
class Junit5TrivialAssertion :
    CallDetector(
        "neverfail-test",
        PROFILE,
        "The assertion cannot fail. Compare the result of the system under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments.map { Kotlin.value(tokens, it) }
        return when (call.simpleName) {
            "assertTrue", "assertFalse" -> {
                val condition = call.link.lambda?.let { tokens.inside(it) } ?: arguments.firstOrNull()
                condition != null && Expressions.trivial(tokens, condition)
            }

            "assertEquals", "assertSame" -> {
                arguments.size >= 2 && Expressions.pair(tokens, arguments[0], arguments[1])
            }

            "assertNotNull" -> {
                arguments.firstOrNull()?.let { tokens.neverNull(it) } == true
            }

            "assertNull" -> {
                arguments.firstOrNull()?.let { it.size == 1 && tokens.isWord(it.first, "null") } == true
            }

            else -> {
                false
            }
        }
    }
}
