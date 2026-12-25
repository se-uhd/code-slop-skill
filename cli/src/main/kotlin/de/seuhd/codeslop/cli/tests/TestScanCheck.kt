package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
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
            }
        return toResult(scanner.scan(paths))
    }

    companion object {
        fun toResult(result: ScanResult): CheckResult =
            CheckResult(
                issues =
                    listOf(
                        result.errors.map {
                            Issue(it.path, it.line, it.message, it.rule != Scanner.SUPPRESSION_COMMENT, it.kind)
                        },
                        result.baselineIssues,
                        result.configIssues
                    ).flatten(),
                failures = result.failures,
                notes = reported(result) + result.notes
            )

        /** The reported findings, each as `path:line: [key] message`, and a row with the reason why they pass. */
        fun reported(result: ScanResult): List<String> {
            if (result.reported.isEmpty()) return emptyList()
            val note =
                "The findings of heuristic rules above do not fail the scan, ${result.reported.size} in all " +
                    "([tests] heuristics = \"${Scanner.REPORT}\")."
            return result.reported.map { it.toString() } + row(REPORTED_COUNT, note)
        }

        private const val REPORTED_COUNT = "reported-issue-count"
    }
}
