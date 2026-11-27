package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Hit
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "shell/bats"

/** The lines of the bodies of the `@test` blocks of a bats file, without the functions that a test defines. */
internal object BatsTests {
    data class Test(
        val lines: List<Int>
    )

    private val function = Regex("""^\s*(?:function\s+[\w:-]+|[\w:-]+\s*\(\s*\))\s*\{?\s*$""")

    fun tests(file: SourceFile): List<Test> {
        val tests = mutableListOf<Test>()
        var current: MutableList<Int>? = null
        var skipDepth = 0
        file.codeLines.forEachIndexed { index, line ->
            val trimmed = line.trim()
            when {
                current == null && trimmed.startsWith("@test") && trimmed.endsWith("{") -> {
                    current = mutableListOf()
                }

                current != null && line.startsWith("}") -> {
                    tests += Test(current)
                    current = null
                }

                current != null && skipDepth > 0 -> {
                    skipDepth += braces(line)
                }

                current != null && function.matches(line) -> {
                    skipDepth = maxOf(braces(line), 1)
                }

                current != null && trimmed.isNotEmpty() -> {
                    current += index + 1
                }
            }
        }
        return tests
    }

    private fun braces(line: String): Int = line.count { it == '{' } - line.count { it == '}' }
}

/** T11: bats ignores the status of a command in an `&&` list unless it is the last command of the test. */
class BatsCheckBeforeAnd : Detector {
    override val rule = "T11"
    override val profile = PROFILE

    private val check = Regex("""^\s*(?:\[\[?\s|test\s|grep\s|\(\()""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        BatsTests.tests(file).flatMap { test ->
            test.lines
                .dropLast(1)
                .filter { line ->
                    val code = file.codeLines[line - 1]
                    check.containsMatchIn(code) && "&&" in code.replace(CONDITIONAL, "")
                }.map { Hit(it, MESSAGE) }
        }

    private companion object {
        val CONDITIONAL = Regex("""\[\[.*?]]""")
        const val MESSAGE =
            "bats ignores the status of a check before && unless it ends the test, so this check never fails. " +
                "Split it into its own line."
    }
}

/** T3: a `run` whose status and output the test never reads. */
class BatsUnreadRun : Detector {
    override val rule = "T3"
    override val profile = PROFILE

    private val run = Regex("""^\s*run\s+(?![!]|-\d)""")
    private val read = Regex("""\$\{?(?:status|output|lines|stderr)\b|\b(?:assert|refute)_\w+""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        BatsTests.tests(file).flatMap { test ->
            test.lines
                .withIndex()
                .filter { (_, line) ->
                    run.containsMatchIn(file.codeLines[line - 1])
                }.mapNotNull { (position, line) ->
                    val rest = test.lines.drop(position + 1).takeWhile { !run.containsMatchIn(file.codeLines[it - 1]) }
                    if (rest.none { read.containsMatchIn(file.lines[it - 1]) }) Hit(line, MESSAGE) else null
                }
        }

    private companion object {
        const val MESSAGE = "The test never reads the status or the output of run, so the command cannot fail the test."
    }
}

class BatsSkipWithoutReason :
    PatternDetector("N5", PROFILE, """^\s*skip\s*$""", "A skip without a reason. Pass the reason.")

class BatsSleep :
    PatternDetector(
        "I5",
        PROFILE,
        """^\s*sleep\s+[\d.]""",
        "A fixed sleep makes the test slow and flaky. Wait for the condition in a loop with a deadline.",
        inLoops = false
    )

class BatsClock :
    PatternDetector("F2", PROFILE, """\$\(\s*date\b""", "The test reads the wall clock.", Severity.CANDIDATE)

class BatsPositionalArguments :
    PatternDetector(
        "I12",
        PROFILE,
        """\$\{[@*]:\s*-\d""",
        "A stub reads arguments by position, so reordering the flags fails the test.",
        Severity.CANDIDATE
    )
