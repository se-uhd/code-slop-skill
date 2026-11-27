package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "go/testing"

/** The test functions of a Go file with the offsets of their bodies. */
internal object GoFunctions {
    private val test = Regex("""^func\s+(Test\w*)\s*\(([^)]*)\)[^{\n]*\{""", RegexOption.MULTILINE)

    data class Function(
        val name: String,
        val parameters: String,
        val start: Int,
        val body: IntRange
    )

    fun tests(file: SourceFile): List<Function> =
        test
            .findAll(file.code)
            .map {
                val open = it.range.last
                Function(it.groupValues[1], it.groupValues[2], it.range.first, open..maxOf(open, file.closing(open)))
            }.toList()

    /** Whether the offset lies in the body of a `for` loop. */
    fun inLoop(
        file: SourceFile,
        offset: Int
    ): Boolean {
        val stack = ArrayDeque<Int>()
        for (i in 0 until offset) {
            when (file.code[i]) {
                '{' -> stack.addLast(i)
                '}' -> stack.removeLastOrNull()
            }
        }
        return stack.any { file.codeLines[file.lineOf(it) - 1].trimStart().startsWith("for") }
    }
}

/** N2: go test does not run a function whose name or signature does not match. */
class GoTestSignature : Detector {
    override val rule = "N2"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        GoFunctions
            .tests(file)
            .filter { it.name != "TestMain" }
            .mapNotNull { function ->
                val lowercase = function.name.length > "Test".length && function.name["Test".length].isLowerCase()
                val signature = !Regex("""^\s*\w+\s+\*testing\.T\s*$""").matches(function.parameters)
                when {
                    lowercase -> "go test does not run ${function.name}, because a lowercase letter follows Test."
                    signature -> "go test does not run ${function.name}, because it does not take a *testing.T."
                    else -> null
                }?.let { Hit(file.lineOf(function.start), it) }
            }
}

/** N5: a skip without a reason. */
class GoSkipWithoutReason :
    PatternDetector("N5", PROFILE, """\bt\.Skip(?:Now)?\(\s*\)""", "A skip without a reason. Pass the reason.")

/** T3c: an `if` whose body only logs, and a test that logs and never fails. */
class GoLogInsteadOfFailure : Detector {
    override val rule = "T3c"
    override val profile = PROFILE

    private val logOnly = Regex("""^(?:\s*t\.Logf?\([^\n]*\)\s*)+$""")
    private val failure = Regex("""\bt\.(?:Error|Errorf|Fatal|Fatalf|Fail|FailNow|Skip\w*)\(|\b(?:require|assert)\.""")
    private val passesT = Regex("""\(\s*t\s*[,)]""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> = logOnlyIfs(file) + logOnlyTests(file)

    private fun logOnlyIfs(file: SourceFile): List<Hit> =
        Regex("""\bif\b[^{\n]*\{""")
            .findAll(file.code)
            .mapNotNull { match ->
                val open = match.range.last
                val close = file.closing(open)
                val body = if (close > open) file.code.substring(open + 1, close) else ""
                val elseFollows =
                    file.code
                        .substring(close + 1)
                        .trimStart()
                        .startsWith("else")
                if (close > open && logOnly.matches(body) && !elseFollows) {
                    Hit(
                        file.lineOf(match.range.first),
                        "The if only logs, so the test passes in the case it checks. Fail."
                    )
                } else {
                    null
                }
            }.toList()

    private fun logOnlyTests(file: SourceFile): List<Hit> =
        GoFunctions.tests(file).mapNotNull { function ->
            val body = file.code.substring(function.body.first, function.body.last + 1)
            if ("t.Log" in body && !failure.containsMatchIn(body) && !passesT.containsMatchIn(body)) {
                Hit(file.lineOf(function.start), "${function.name} logs but never fails, so it cannot catch a bug.")
            } else {
                null
            }
        }
}

/** I5: a fixed sleep in a unit test, outside a polling loop. */
class GoSleep : Detector {
    override val rule = "I5"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> {
        val tags = context.ruleConfig(rule).strings("go-build-tags") ?: listOf("e2e", "integration", "probe", "smoke")
        val buildLine = file.lines.firstOrNull { it.startsWith("//go:build") }.orEmpty()
        if (tags.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(buildLine) }) return emptyList()
        return Regex("""\btime\.Sleep\(""")
            .findAll(file.code)
            .filter { !GoFunctions.inLoop(file, it.range.first) }
            .map { Hit(file.lineOf(it.range.first), MESSAGE) }
            .toList()
    }

    private companion object {
        const val MESSAGE = "A fixed sleep makes the test slow and flaky. Wait for the event, or poll with a deadline."
    }
}

/** T1b: the test sets a timing value of the code under test. */
class GoTimingField :
    PatternDetector(
        "T1b",
        PROFILE,
        """^\s*[\w.]*(?:Timeout|Wait)\w*\s*=[^=]""",
        "The test sets a timing value of the code under test, so deleting it from the production code goes " +
            "unnoticed. Test the default, or inject a clock."
    )

/** I1c: a sentinel error compared by its text. */
class GoSentinelText :
    PatternDetector(
        "I1c",
        PROFILE,
        """strings\.(?:Contains|HasPrefix|HasSuffix)\(\s*\w+\.Error\(\)\s*,\s*[\w.]+\.Error\(\)\s*\)|""" +
            """\.Error\(\)\s*[!=]=\s*[\w.]+\.Error\(\)""",
        "The test compares a sentinel error by its text, so wrapping with %v instead of %w passes. Use errors.Is."
    )

/** T3: a comparison of a value with itself. */
class GoTrivialComparison :
    PatternDetector(
        "T3",
        PROFILE,
        """\bif\s+([\w.]+)\s*!=\s*\1\s*\{""",
        "The condition compares a value with itself, so the check never fails."
    )

/** F2: the wall clock. */
class GoClock :
    PatternDetector("F2", PROFILE, """\btime\.Now\(\)""", "The test reads the wall clock.", Severity.CANDIDATE)

/** T9: a fake logger that drops the fields of a log call. */
class GoLossyFakeLogger :
    PatternDetector(
        "T9",
        PROFILE,
        """func\s*\([^)]*\)\s*(?:Log|Debug|Info|Warn|Error)\w*\(\s*\w+\s+string\s*,\s*_\s+\.\.\.""",
        "The fake drops the fields of a log call, so a rule about the fields cannot be tested.",
        Severity.CANDIDATE
    )
