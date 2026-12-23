package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.jq.JqCalls
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "shell/bats"

/**
 * `neverfail-test`: a `jq -e` call whose last output compares an expression with itself, such as
 * `jq -e -n '"x" as $x | $x == $x'`. The output is always true, so the check always exits with 0.
 */
class BatsJqSelfComparison : Detector {
    override val rule = "neverfail-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        JqCalls
            .of(file)
            .filter { it.checks && !it.inverted && it.program.comparesWithItself }
            .map { DetectorIssue(file.lineOf(it.command.start), MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "The check never fails, because the filter of jq -e compares a value with itself. Compare with the " +
                "expected value."
    }
}

/**
 * `production-logic-in-test` as a warning: the expected value of a check (`CheckOperands`) runs a function of a
 * production jq module (`JqModules`), such as `[ "$out" = "$(jq -L lib 'include "report"; summary' in.json)" ]`. A
 * review decides whether the module is the system under test.
 */
class BatsExpectedFromModule : Detector {
    override val rule = "production-logic-in-test"
    override val profile = PROFILE
    override val severity = Severity.WARNING

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val calls = JqModules.of(file, context)
        return file.shellTree.commands
            .filter { it.statement.substitution == null && BatsTests.check(it) }
            .mapNotNull { check ->
                val inside = calls.filter { it.offset in check.start until check.end }
                val expected = inside.filter { CheckOperands.expected(check, it.offset) }
                expected.takeIf { it.isNotEmpty() }?.let { DetectorIssue(file.lineOf(check.start), message(it)) }
            }
    }

    private fun message(calls: List<JqModules.ModuleCall>): String {
        val functions = calls.map { "${it.function} of ${it.path}" }.distinct()
        return "The expected value comes from ${functions.joinToString(" and ")}. A defect in this production " +
            "code also changes the expected value. Write the expected value as a literal."
    }
}
