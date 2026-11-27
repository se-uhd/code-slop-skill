package de.seuhd.codeslop.cli.tests

/** A hit of a detector in a test file. */
data class Finding(
    val path: String,
    val line: Int,
    val rule: String,
    val severity: Severity,
    val message: String
) {
    override fun toString(): String = "$path:$line: [$rule] $message"
}

/**
 * The result of a scan. [errors] fail the scan, [tolerated] are errors that the baseline allows, and [candidates] need
 * judgment. [baselineViolations] are entries of the baseline that no longer match the code, and [reported] are the
 * findings of heuristic rules that `[tests] heuristics = "report"` only reports. [notes] tell the reader what to do
 * next, such as the form of an exemption comment. [configViolations] are rules that the configuration turns off
 * without a reason.
 */
data class ScanResult(
    val errors: List<Finding>,
    val tolerated: List<Finding>,
    val candidates: List<Finding>,
    val baselineViolations: List<String>,
    val failures: List<String>,
    val reported: List<Finding> = emptyList(),
    val notes: List<String> = emptyList(),
    val configViolations: List<String> = emptyList()
)
