package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.util.Git

/** `scan-tests` as a check: the errors of the test files of the target, or of every test file. */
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
                    Git
                        .run(
                            request.root,
                            "diff-tree",
                            "--no-commit-id",
                            "--name-only",
                            "-r",
                            "--root",
                            "--diff-filter=d",
                            target.range.removeSuffix("^!")
                        )?.lines()
                        ?.filter { it.isNotBlank() }
                        .orEmpty()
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
                        result.baselineViolations.map {
                            Violation(
                                it.substringBefore(": "),
                                null,
                                it.substringAfter(": ")
                            )
                        },
                failures = result.failures,
                notes = reported(result)
            )

        /** The reported findings, each as `path:line: [ID] message`, and a line that says why they pass. */
        fun reported(result: ScanResult): List<String> =
            if (result.reported.isEmpty()) {
                emptyList()
            } else {
                result.reported.map { it.toString() } +
                    "${result.reported.size} findings of heuristic rules are reported, not errors " +
                    "([tests] heuristics = \"${Scanner.REPORT}\")."
            }
    }
}
