package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext

private const val PROFILE = "kotlin/junit5"
private val JUNIT = arrayOf("org.junit.", "kotlin.test.")

/** N1: JUnit runs no test function that returns a value, such as an expression body that ends with an assertion. */
class Junit5TestReturnsValue : Detector {
    override val rule = "N1"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Kotlin
            .annotations(file)
            .filter { it.of(TESTS, *JUNIT) }
            .mapNotNull { Kotlin.function(file, it.end) }
            .distinct()
            .filter { returnsValue(file.tokens, it) }
            .map { Finding(file.tokens.line(it), MESSAGE) }

    private fun returnsValue(
        tokens: Tokens,
        function: Int
    ): Boolean {
        val parameters =
            tokens.firstAfter(function) { tokens.isSymbol(it, "(") }?.let { tokens.pair(it) } ?: return false
        val close = parameters.last
        val end =
            if (tokens.isSymbol(close + 1, ":")) {
                tokens.firstAfter(close) { tokens.isSymbol(it, "=") || tokens.isSymbol(it, "{") } ?: tokens.size
            } else {
                close + 1
            }
        val type = (close + 2) until end
        return if (type.isEmpty()) {
            tokens.isSymbol(end, "=") && !unitBody(tokens, end + 1)
        } else {
            Expressions.simpleType(tokens.render(type).replace(" ", "")) != "Unit"
        }
    }

    private fun unitBody(
        tokens: Tokens,
        start: Int
    ): Boolean =
        tokens.isWord(start, "runTest", "Unit") ||
            (tokens.isWord(start, "runBlocking") && tokens.isSymbol(start + 1, "<") && tokens.isWord(start + 2, "Unit"))

    private companion object {
        private val TESTS = setOf("Test", "ParameterizedTest", "RepeatedTest")
        const val MESSAGE =
            "JUnit does not run a test function that returns a value. Write a block body, or end it with Unit."
    }
}

/** N5: a disabled test without a reason of at least two words, as an exemption comment needs. */
class Junit5DisabledWithoutReason : Detector {
    override val rule = "N5"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Kotlin
            .annotations(file)
            .filter { it.of(setOf("Disabled", "Ignore"), "org.junit.") }
            .filter { annotation ->
                WORD.findAll(annotation.arguments?.let { Kotlin.reason(file.tokens, it) }.orEmpty()).count() <
                    MIN_WORDS
            }.map { Finding(file.tokens.line(it.at), MESSAGE) }

    private companion object {
        private val WORD = Regex("[A-Za-z]{2,}")
        const val MIN_WORDS = 2
        const val MESSAGE =
            "A disabled test without a reason. Name the reason and the issue in @Disabled(\"...\"), or delete the test."
    }
}

/** N8: a catch that also swallows the AssertionError of a failed assertion. */
class Junit5CatchesAssertionError : Detector {
    override val rule = "N8"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { tokens.isWord(it, "catch") && tokens.isSymbol(it + 1, "(") }
            .filter { catch ->
                val inside = tokens.inside(catch + 1)
                val type = inside.firstOrNull { tokens.isSymbol(it, ":") }?.let { (it + 1)..inside.last }
                type != null &&
                    Expressions.simpleType(file.imports.resolve(tokens.render(type).replace(" ", ""))) in CAUGHT
            }.map { Finding(tokens.line(it), MESSAGE) }
    }

    private companion object {
        private val CAUGHT = setOf("Throwable", "AssertionError", "Error", "org.opentest4j.AssertionFailedError")
        const val MESSAGE =
            "The catch also swallows the AssertionError of a failed assertion. " +
                "Catch the exception that the code throws."
    }
}

/** N9: an expected exception so broad that the test passes for the wrong failure. */
class Junit5BroadException :
    CallDetector(
        "N9",
        PROFILE,
        "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val type = call.link.typeArguments ?: call.arguments.firstOrNull()?.let { Expressions.classLiteral(tokens, it) }
        return call.simpleName == "assertFails" ||
            (
                call.simpleName in setOf("assertThrows", "assertFailsWith") && type != null &&
                    Expressions.broad(tokens, type)
            )
    }
}

/** F6: a retry that hides a flaky test. */
class Junit5Retry : Detector {
    override val rule = "F6"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        Kotlin
            .annotations(file)
            .filter { it.of(setOf("RetryingTest"), "org.junitpioneer.") }
            .map { Finding(file.tokens.line(it.at), "A retry hides a flaky test. Fix the cause of the flakiness.") }
}

/** T3: an assertion that cannot fail. */
class Junit5TrivialAssertion :
    CallDetector(
        "T3",
        PROFILE,
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    ) {
    override fun matches(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments
        return when (call.simpleName) {
            "assertTrue", "assertFalse" -> {
                val condition = call.link.lambda?.let { tokens.inside(it) } ?: arguments.firstOrNull()
                condition != null && Expressions.trivial(tokens, condition)
            }

            "assertEquals", "assertSame" -> {
                arguments.size >= 2 && Expressions.pair(tokens, arguments[0], arguments[1])
            }

            else -> {
                false
            }
        }
    }
}

internal fun Token.isString(): Boolean = kind == Token.Kind.STRING
