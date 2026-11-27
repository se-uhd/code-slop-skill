package de.seuhd.codeslop.cli.tests

/** A finding of a detector in a test file, with its path and its rule. */
data class ScanFinding(
    val path: String,
    val line: Int,
    val rule: String,
    val severity: Severity,
    val message: String
) {
    override fun toString(): String = "$path:$line: [$rule] $message"
}

/**
 * The result of a scan. [errors] fail the scan, and [tolerated] are the errors that the baseline allows. [candidates]
 * need judgment, and [reported] are the findings of heuristic rules that `[tests] heuristics = "report"` only reports.
 * [baselineViolations] are entries of the baseline that no longer match the code, and [configViolations] are rules that
 * the configuration turns off without a reason. [notes] tell the reader what to do next, such as the form of an
 * exemption comment.
 */
data class ScanResult(
    val errors: List<ScanFinding>,
    val tolerated: List<ScanFinding>,
    val candidates: List<ScanFinding>,
    val baselineViolations: List<String>,
    val failures: List<String>,
    val reported: List<ScanFinding> = emptyList(),
    val notes: List<String> = emptyList(),
    val configViolations: List<String> = emptyList()
)
