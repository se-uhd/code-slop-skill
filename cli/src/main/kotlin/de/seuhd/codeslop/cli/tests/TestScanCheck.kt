package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.util.Git

/** `scan-tests` as a check: the errors in the test files of the target, or in all test files. */
class TestScanCheck : Check {
    override val name = "scan-tests"

    override fun check(request: CheckRequest): CheckResult {
        val scanner = Scanner(request.root, request.config)
        val paths =
            when (val target = request.target) {
                is CheckTarget.Files -> {
                    target.paths.map { it.toString() }.ifEmpty { null }
                }

                is CheckTarget.Commits -> {
                    Git.commitFiles(request.root, target.range.removeSuffix("^!"))
                }

                is CheckTarget.MessageFile -> {
                    emptyList()
                }
            }
        return toResult(scanner.scan(paths))
    }

    companion object {
        fun toResult(result: ScanResult): CheckResult =
            CheckResult(
                violations =
                    result.errors.map { Violation(it.path, it.line, "[${it.rule}] ${it.message}") } +
                        (result.baselineViolations + result.configViolations).map {
                            Violation(
                                it.substringBefore(": "),
                                null,
                                it.substringAfter(": ")
                            )
                        },
                failures = result.failures,
                notes = reported(result) + result.notes
            )

        /** The reported findings, each as `path:line: [key] message`, and a line with the reason why they pass. */
        fun reported(result: ScanResult): List<String> {
            if (result.reported.isEmpty()) return emptyList()
            val note =
                "${result.reported.size} findings of heuristic rules do not fail the scan " +
                    "([tests] heuristics = \"${Scanner.REPORT}\")."
            return result.reported.map { it.toString() } + note
        }
    }
}
