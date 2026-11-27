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
 * The result of a scan. [errors] fail the scan, [tolerated] are errors that the baseline allows, [candidates] need
 * judgment, and [baselineViolations] are entries of the baseline that no longer match the code.
 */
data class ScanResult(
    val errors: List<Finding>,
    val tolerated: List<Finding>,
    val candidates: List<Finding>,
    val baselineViolations: List<String>,
    val failures: List<String>
)
