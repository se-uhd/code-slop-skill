package de.seuhd.codeslop.cli.tests.detectors

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.ScanResult
import de.seuhd.codeslop.cli.tests.Scanner
import java.nio.file.Files
import java.nio.file.Path

/**
 * Scans the test files of a repository in [root] with every detector and every profile, as a repository scan does,
 * without Git and without a baseline. The repository holds only the files that a call writes. [detectors] can narrow
 * the scan to the detectors of one variation of a rule ID that several variations report.
 */
class RepositoryScan(
    private val root: Path,
    private val config: Config = Config.EMPTY,
    private val detectors: List<Detector> = Detectors.all
) {
    /** The result of a scan of [paths] among [files], by path and text. */
    fun scan(
        files: Map<String, String>,
        paths: List<String> = files.keys.toList()
    ): ScanResult {
        files.forEach { (path, text) ->
            val target = root.resolve(path)
            Files.createDirectories(target.parent)
            Files.writeString(target, text)
        }
        return Scanner(
            root,
            config,
            detectors = detectors,
            files = files.keys.toList()
        ).scan(paths, Baseline(emptyMap()))
    }

    /** The error lines of [rule] in the test file [path] with [text], next to the [production] files. */
    fun errors(
        rule: String,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<Int> = scan(production + (path to text), listOf(path)).errors.filter { it.rule == rule }.map { it.line }

    /** The lines of the warnings of [rule] in the test file [path] with [text], next to the [production] files. */
    fun candidates(
        rule: String,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<Int> = scan(production + (path to text), listOf(path)).candidates.filter { it.rule == rule }.map { it.line }
}
