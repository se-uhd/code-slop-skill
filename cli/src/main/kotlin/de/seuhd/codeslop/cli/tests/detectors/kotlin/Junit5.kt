package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.pair
import de.seuhd.codeslop.cli.tests.CallDetector
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext

private const val PROFILE = "kotlin/junit5"
private val JUNIT = arrayOf("org.junit.", "kotlin.test.")

/**
 * N1: JUnit runs no test function that returns a value, such as an expression body that ends with an assertion, no
 * private test function, and no test of an inner class without `@Nested`.
 */
class Junit5RejectedTest : Detector {
    override val rule = "N1"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val annotations = Kotlin.annotations(file)
        val functions =
            annotations
                .filter { it.of(TESTS, *JUNIT) }
                .mapNotNull { annotation -> Kotlin.function(file, annotation.end)?.let { annotation to it } }
                .distinctBy { it.second }
                .mapNotNull { (annotation, function) ->
                    when {
                        returnsValue(tokens, function) -> Finding(tokens.line(function), MESSAGE)

                        Kotlin.modified(
                            tokens,
                            annotation.end,
                            function,
                            "private"
                        ) -> Finding(tokens.line(function), PRIVATE)

                        else -> null
                    }
                }
        val nested =
            annotations
                .filter {
                    it.of(
                        setOf("Nested"),
                        *JUNIT
                    )
                }.mapNotNull { Kotlin.declaration(file, it.end) }
        val inner =
            tokens.indices
                .filter { tokens.isWord(it, "inner") && tokens.isWord(it + 1, "class") && it !in nested }
                .filter { index -> testsIn(file, index, annotations) }
                .map { Finding(tokens.line(it), INNER) }
        return (functions + inner).sortedBy { it.line }
    }

    private fun testsIn(
        file: SourceFile,
        inner: Int,
        annotations: List<Annotation>
    ): Boolean {
        val tokens = file.tokens
        val body = tokens.forward(inner + 2).firstOrNull { tokens.isSymbol(it, "{") || tokens.isSymbol(it, "}") }
        val range = body?.takeIf { tokens.isSymbol(it, "{") }?.let { tokens.inside(it) } ?: return false
        return annotations.any { it.at in range && it.of(TESTS, *JUNIT) }
    }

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
        const val PRIVATE = "JUnit does not run a private test function. Remove private."
        const val INNER = "JUnit does not run the tests of an inner class without @Nested. Add @Nested."
    }
}

/**
 * N5: a disabled test without a reason of at least two words, as an exemption comment needs, and a test that skips
 * itself without such a reason: an assumption with a constant that always skips, such as `assumeTrue(false)`,
 * `Assumptions.abort()`, or `throw TestAbortedException()`.
 */
class Junit5DisabledWithoutReason : Detector {
    override val rule = "N5"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        val disabled =
            Kotlin
                .annotations(file)
                .filter { it.of(setOf("Disabled", "Ignore"), "org.junit.") }
                .filter { annotation ->
                    words(annotation.arguments?.let { Kotlin.reason(tokens, it) }.orEmpty()) < MIN_WORDS
                }.map { Finding(tokens.line(it.at), MESSAGE) }
        val skips = file.calls.filter { skips(file, it) }.map { Finding(it.line, SKIP) }
        return (disabled + skips).distinct().sortedBy { it.line }
    }

    private fun skips(
        file: SourceFile,
        call: Call
    ): Boolean {
        val tokens = file.tokens
        val arguments = call.arguments
        val reason = arguments.drop(if (call.simpleName == "abort" || call.simpleName == ABORTED) 0 else 1)
        val unexplained = words(reason.joinToString(" ") { range -> stringsOf(tokens, range) }) < MIN_WORDS
        val constant = arguments.firstOrNull()?.takeIf { it.count() == 1 }?.let { tokens[it.first].text }
        val junit =
            call.name.startsWith("org.junit.") || call.name.startsWith("Assumptions.") || call.simpleName == ABORTED
        return junit && unexplained &&
            when (call.simpleName) {
                "assumeTrue" -> constant == "false"
                "assumeFalse" -> constant == "true"
                "abort" -> true
                ABORTED -> tokens.isWord(call.chain.start - 1, "throw")
                else -> false
            }
    }

    private fun stringsOf(
        tokens: Tokens,
        range: IntRange
    ): String = range.filter { tokens[it].isString() }.joinToString(" ") { tokens[it].text }

    private fun words(text: String): Int = WORD.findAll(text).count()

    private companion object {
        private val WORD = Regex("[A-Za-z]{2,}")
        const val MIN_WORDS = 2
        const val ABORTED = "TestAbortedException"
        const val MESSAGE =
            "A disabled test without a reason. Name the reason and the issue in @Disabled(\"...\"), or delete the test."
        const val SKIP = "The test always skips itself without a reason. Fix it, or disable it with a reason."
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
                    Expressions
                        .simpleType(file.imports.resolve(tokens.render(type).replace(" ", "")))
                        .let { it in CAUGHT || it.substringAfterLast('.') == "AssertionFailedError" }
            }.map { Finding(tokens.line(it), MESSAGE) }
    }

    private companion object {
        private val CAUGHT = setOf("Throwable", "AssertionError", "Error", "AssertionFailedError")
        const val MESSAGE =
            "The catch also swallows the AssertionError of a failed assertion. " +
                "Catch the exception that the code throws."
    }
}

/**
 * N9: an expected exception so broad that the test passes for the wrong failure, also `runCatching { }.isFailure` in
 * `assertTrue`, which holds for any throwable.
 */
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
        val condition = call.arguments.firstOrNull()?.let { Kotlin.value(tokens, it) }
        val outcome = if (call.simpleName == "assertTrue") "isFailure" else "isSuccess"
        val caught =
            call.simpleName in setOf("assertTrue", "assertFalse") && condition != null &&
                tokens.isWord(condition.first, "runCatching") && tokens.isSymbol(condition.first + 1, "{") &&
                tokens.partner(condition.first + 1) == condition.last - 2 && tokens.isWord(condition.last, outcome)
        return call.simpleName == "assertFails" || caught ||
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
                arguments.firstOrNull()?.let { Expressions.literal(tokens, it) && !tokens.isWord(it.first, "null") } ==
                    true
            }

            "assertNull" -> {
                arguments.firstOrNull()?.let { it.count() == 1 && tokens.isWord(it.first, "null") } == true
            }

            else -> {
                false
            }
        }
    }
}

internal fun Token.isString(): Boolean = kind == Token.Kind.STRING
