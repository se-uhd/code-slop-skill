package de.seuhd.codeslop.cli.tests.detectors

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.ScanResult
import de.seuhd.codeslop.cli.tests.Scanner
import java.nio.file.Files
import java.nio.file.Path

/**
 * Scans the test files of a repository in [root] with every detector and every profile, as a scan of the repository
 * does, without Git and without a baseline. The files of the repository are the files that a call writes.
 */
class RepositoryScan(
    private val root: Path,
    private val config: Config = Config.EMPTY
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
        return Scanner(root, config, files = files.keys.toList()).scan(paths, Baseline(emptyMap()))
    }

    /** The lines of the errors of [rule] in the test file [path] with [text], next to the [production] files. */
    fun errors(
        rule: String,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<Int> = scan(production + (path to text), listOf(path)).errors.filter { it.rule == rule }.map { it.line }

    /** The lines of the candidates of [rule] in the test file [path] with [text], next to the [production] files. */
    fun candidates(
        rule: String,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<Int> = scan(production + (path to text), listOf(path)).candidates.filter { it.rule == rule }.map { it.line }
}
