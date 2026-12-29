package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * A detector that reports a skip without a reason. The comparison of a change with its base ([Weakening]) takes the
 * skips with a reason from it, so that the scan and the comparison read the reason of a skip with the same code.
 */
interface SkipDetector : Detector {
    /** The offsets of the skips in [file] that give a reason and that [detect] does not report. */
    fun reasoned(file: SourceFile): List<Int>
}
