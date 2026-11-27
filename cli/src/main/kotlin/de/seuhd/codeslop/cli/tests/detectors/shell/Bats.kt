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

/**
 * T11: bats ignores the status of a command in an `&&` list unless it is the last command of the test, and Bash before
 * 4.1 does not end a test on a failed `[[ ]]` or `(( ))` unless it is the last command or `|| false` follows it.
 */
class BatsCheckBeforeAnd : Detector {
    override val rule = "T11"
    override val profile = PROFILE

    private val check = Regex("""^\s*(?:\[\[?\s|test\s|grep\s|\(\()""")
    private val conditional = Regex("""^\s*(?:\[\[|\(\()""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        BatsTests.tests(file).flatMap { test ->
            test.lines.dropLast(1).mapNotNull { line ->
                val code = file.codeLines[line - 1]
                val outside = code.replace(CONDITIONAL, "")
                when {
                    check.containsMatchIn(code) && "&&" in outside -> Hit(line, AND)
                    conditional.containsMatchIn(code) && "||" !in outside -> Hit(line, OLD_BASH)
                    else -> null
                }
            }
        }

    private companion object {
        private val CONDITIONAL = Regex("""\[\[.*?]]|\(\(.*?\)\)""")
        const val AND =
            "bats ignores the status of a check before && unless it ends the test, so this check never fails. " +
                "Split it into its own line."
        const val OLD_BASH =
            "Bash before 4.1 ignores a failed [[ ]] or (( )) unless it ends the test. Append || false, or use [ ]."
    }
}

/** F6: `BATS_TEST_RETRIES` runs a failed test again, so a flaky test passes. */
class BatsRetry :
    PatternDetector(
        "F6",
        PROFILE,
        """\bBATS_TEST_RETRIES=["']?[1-9]""",
        "A retry hides a flaky test. Remove BATS_TEST_RETRIES, and fix the cause of the flakiness."
    )

/** N6: the tag `bats:focus` in a comment `# bats test_tags=` or `# bats file_tags=` runs the tagged tests alone. */
class BatsFocusedTest : Detector {
    override val rule = "N6"
    override val profile = PROFILE

    private val tag = Regex("""^\s*#\s*bats\s+(?:test|file)_tags=.*\bbats:focus\b""")

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        file.lines.withIndex().filter { tag.containsMatchIn(it.value) }.map {
            Hit(it.index + 1, "The tag bats:focus turns off every other test. Remove it.")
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
        inPollingLoops = false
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
