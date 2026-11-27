package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/** N6: a focused test turns off every other test of the file. */
abstract class FocusedTest(
    profile: String
) : PatternDetector(
        "N6",
        profile,
        """\b(?:(?:it|test|describe)(?:\.describe)?\.only|f(?:it|describe))\s*\(""",
        "A focused test turns off every other test of the file. Remove .only."
    )

/** N5: a skipped test. */
abstract class SkippedTest(
    profile: String
) : PatternDetector(
        "N5",
        profile,
        """\b(?:(?:it|test|describe)(?:\.describe)?\.(?:skip|fixme)|x(?:it|test|describe))\s*\(""",
        "A skipped test. Fix it, or delete it."
    )

/** N9: a matcher that accepts any error. */
abstract class ThrowWithoutType(
    profile: String
) : PatternDetector(
        "N9",
        profile,
        """(?<!\.not)\.(?:toThrow|toThrowError)\(\s*\)""",
        "The test passes for any error. Pass the expected error class or message."
    )

/** N4: `expect(x)` without a matcher checks nothing. */
abstract class ExpectWithoutMatcher(
    final override val profile: String
) : Detector {
    override val rule = "N4"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        Regex("""(?<![.\w])expect\s*\(""")
            .findAll(file.code)
            .filter { match ->
                val close = file.closing(match.range.last)
                close >= 0 && file.code
                    .substring(close + 1)
                    .trimStart()
                    .firstOrNull() != '.'
            }.map { Hit(file.lineOf(it.range.first), "expect without a matcher checks nothing. Add a matcher.") }
            .toList()
}

/**
 * N3: an asynchronous assertion that nobody awaits, so its failure never reaches the test. [matchers] are the
 * asynchronous matchers of the framework, and `.resolves`, `.rejects`, and `expect.poll` are asynchronous everywhere.
 */
abstract class AsyncWithoutAwait(
    final override val profile: String,
    private val matchers: Set<String>
) : Detector {
    override val rule = "N3"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        Regex("""(?<![.\w])expect(?:\.soft|\.poll)?\s*\(""")
            .findAll(file.code)
            .filter { asynchronous(file, it) && !awaited(file, it.range.first) }
            .map { Hit(file.lineOf(it.range.first), MESSAGE) }
            .toList()

    private fun asynchronous(
        file: SourceFile,
        match: MatchResult
    ): Boolean {
        val close = file.closing(match.range.last)
        val rest = if (close < 0) "" else file.code.substring(close + 1)
        val chain = Regex("""^(?:\s*\.\s*\w+)+""").find(rest)?.value.orEmpty()
        val names = Regex("""\w+""").findAll(chain).map { it.value }.toList()
        val chained = "resolves" in names || "rejects" in names || names.lastOrNull() in matchers
        return match.value.contains(".poll") || (close >= 0 && chained)
    }

    private fun awaited(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val before = file.code.substring(0, offset)
        val statement = before.substring(maxOf(before.lastIndexOfAny(charArrayOf(';', '{', '}', '\n')) + 1, 0))
        val previousLine = before.trimEnd().substringAfterLast('\n')
        return Regex("""\b(?:await|return|void)\b""").containsMatchIn(statement) ||
            Regex("""\b(?:await|return)\s*$""").containsMatchIn(previousLine) ||
            Regex("""=>\s*$""").containsMatchIn(statement)
    }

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

/** I2: call counts. */
abstract class CallCounts(
    profile: String
) : PatternDetector(
        "I2",
        profile,
        """\.toHaveBeenCalledTimes\(|\.toHaveBeenNthCalledWith\(""",
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome.",
        Severity.CANDIDATE
    )

/** T3: an assertion that cannot fail. */
abstract class TrivialExpect(
    profile: String
) : PatternDetector(
        "T3",
        profile,
        """\bexpect\s*\(\s*(true|false|[\w.]+)\s*\)\s*\.(?:toBe|toEqual|toStrictEqual)\s*\(\s*\1\s*\)""",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    )

/** N11: a weak assertion where the test knows the exact value. */
abstract class WeakExpect(
    profile: String
) : PatternDetector(
        "N11",
        profile,
        """\.(?:toBeTruthy|toBeDefined)\(\s*\)""",
        "A weak assertion. Assert the exact value if the test knows it.",
        Severity.CANDIDATE
    )
