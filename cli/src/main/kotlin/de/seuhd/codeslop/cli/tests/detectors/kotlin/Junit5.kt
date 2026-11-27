package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext

private const val PROFILE = "kotlin/junit5"
private const val BROAD = "(?:Exception|RuntimeException|Throwable|Error)"

/** N1: JUnit runs no test function that returns a value, such as an expression body that ends with an assertion. */
class Junit5TestReturnsValue : Detector {
    override val rule = "N1"
    override val profile = PROFILE

    private val annotation = Regex("""@(?:Test|ParameterizedTest|RepeatedTest)\b""")
    private val function = Regex("""\bfun\s+(?:`[^`]*`|\w+)\s*\(""")
    private val unitBody = Regex("""^(?:runTest\b|runBlocking\s*<\s*Unit\s*>|Unit\b)""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        annotation
            .findAll(file.code)
            .mapNotNull { function.find(file.code, it.range.last) }
            .distinct()
            .filter { returnsValue(file, it) }
            .map { Hit(file.lineOf(it.range.first), MESSAGE) }
            .toList()

    private fun returnsValue(
        file: SourceFile,
        declaration: MatchResult
    ): Boolean {
        val close = file.closing(declaration.range.last)
        if (close < 0) return false
        val rest = file.code.substring(close + 1).trimStart()
        val typed = rest.startsWith(":")
        val returnType = if (typed) rest.drop(1).trimStart().takeWhile { it.isLetterOrDigit() || it in "<>?._" } else ""
        val body =
            if (typed) {
                rest
                    .drop(1)
                    .trimStart()
                    .drop(returnType.length)
                    .trimStart()
            } else {
                rest
            }
        val expression = body.startsWith("=") && !unitBody.containsMatchIn(body.drop(1).trimStart())
        return (typed && returnType != "Unit") || expression
    }

    private companion object {
        const val MESSAGE =
            "JUnit does not run a test function that returns a value. Write a block body, or end it with Unit."
    }
}

/** N5: a disabled test without a reason of at least two words, as an escape hatch needs. */
class Junit5DisabledWithoutReason :
    PatternDetector(
        "N5",
        PROFILE,
        """@(?:Disabled|Ignore)\b""",
        "A disabled test without a reason. Name the reason and the issue in @Disabled(\"...\"), or delete the test."
    ) {
    private val reason = Regex("""^\s*\(\s*"([^"]*)"""")

    override fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean {
        val text =
            reason
                .find(file.text.substring(match.range.last + 1))
                ?.groupValues
                ?.get(1)
                .orEmpty()
        return Regex("[A-Za-z]{2,}").findAll(text).count() < MIN_REASON_WORDS
    }

    private companion object {
        const val MIN_REASON_WORDS = 2
    }
}

/** N8: a catch that also swallows the AssertionError of a failed assertion. */
class Junit5CatchesAssertionError :
    PatternDetector(
        "N8",
        PROFILE,
        """\bcatch\s*\(\s*\w+\s*:\s*(?:Throwable|AssertionError|Error)\s*\)""",
        "The catch also swallows the AssertionError of a failed assertion. Catch the exception that the code throws."
    )

/** N9: an expected exception so broad that the test passes for the wrong failure. */
class Junit5BroadException :
    PatternDetector(
        "N9",
        PROFILE,
        """(?:assertThrows|assertFailsWith)\s*<\s*$BROAD\s*>|assertThrows\s*\(\s*$BROAD::class""",
        "The expected exception is so broad that the test passes for the wrong failure. Expect the exact type."
    )

/** F6: a retry that hides a flaky test. */
class Junit5Retry :
    PatternDetector("F6", PROFILE, """@RetryingTest\b""", "A retry hides a flaky test. Fix the cause of the flakiness.")

/** T3: an assertion that cannot fail. */
class Junit5TrivialAssertion :
    PatternDetector(
        "T3",
        PROFILE,
        """\bassert(?:True|Equals|Same)\s*\(\s*true\s*\)|\bassertFalse\s*\(\s*false\s*\)|""" +
            """\bassert(?:Equals|Same)\s*\(\s*([\w.]+)\s*,\s*\1\s*\)""",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    )
