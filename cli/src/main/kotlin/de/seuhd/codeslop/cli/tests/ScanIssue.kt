package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row

/**
 * An issue of a detector in a test file, with its path and its rule. The [kind] of its row is the rule ID or the
 * variation ID of the detector (ADR 018), or what an issue of a suppression comment found.
 */
data class ScanIssue(
    val path: String,
    val line: Int,
    val rule: String,
    val severity: Severity,
    val message: String,
    val kind: String = rule
) {
    override fun toString(): String = row(kind, message, path, line)
}

/**
 * The result of a scan. [errors] fail the scan, and [tolerated] are the errors that the baseline allows. [candidates]
 * are warnings, which need judgment, and [reported] are issues of heuristic rules that
 * `[tests] heuristics = "report"` only reports. [baselineIssues] are baseline entries that allow more errors than
 * the scan found, and [configIssues] are problems in the configuration, such as a rule turned off without a
 * reason. [notes] give the reader the next step, such as the form of a suppression comment.
 */
data class ScanResult(
    val errors: List<ScanIssue>,
    val tolerated: List<ScanIssue>,
    val candidates: List<ScanIssue>,
    val baselineIssues: List<Issue>,
    val failures: List<String>,
    val reported: List<ScanIssue> = emptyList(),
    val notes: List<String> = emptyList(),
    val configIssues: List<Issue> = emptyList()
)
