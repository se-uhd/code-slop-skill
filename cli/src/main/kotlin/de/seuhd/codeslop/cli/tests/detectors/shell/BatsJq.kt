package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.jq.JqCalls
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

private const val PROFILE = "shell/bats"

/**
 * `always-passing-test`: a call of jq with `-e` whose last output compares an expression with itself, such as
 * `jq -e -n '"x" as $x | $x == $x'`. The output is always true, so the status of the check is always 0.
 */
class BatsJqSelfComparison : Detector {
    override val rule = "always-passing-test"
    override val profile = PROFILE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        JqCalls
            .of(file)
            .filter { it.checks && !it.negated && it.program?.comparesWithItself == true }
            .map { Finding(file.lineOf(it.command.offset), MESSAGE) }
            .distinct()

    private companion object {
        const val MESSAGE =
            "The filter of jq -e compares a value with itself, so the check never fails. Compare with the expected " +
                "value."
    }
}

/**
 * `expected-from-code-under-test` as a candidate: the expected value of a check (`CheckOperands`) runs a function of a
 * production module of jq (`JqModules`), such as `[ "$out" = "$(jq -L lib 'include "report"; summary' in.json)" ]`.
 * Whether the module is the code under test needs a review.
 */
class BatsExpectedFromModule : Detector {
    override val rule = "expected-from-code-under-test"
    override val profile = PROFILE
    override val severity = Severity.CANDIDATE

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val calls = JqModules.of(file, context)
        return ShellCommands(file)
            .logical
            .filter(BatsTests::check)
            .mapNotNull { check ->
                val inside = calls.filter { it.offset in check.offset until check.end }
                val expected = inside.filter { CheckOperands.expected(check, it.offset) }
                expected.takeIf { it.isNotEmpty() }?.let { Finding(file.lineOf(check.offset), message(it)) }
            }
    }

    private fun message(calls: List<JqModules.ModuleCall>): String {
        val functions = calls.map { "${it.function} of ${it.path}" }.distinct()
        return "The expected value comes from ${functions.joinToString(" and ")}, so a defect of this production " +
            "code also changes the expected value. Write the expected value as a literal."
    }
}
