package de.seuhd.codeslop.cli.tests.detectors

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import java.nio.file.Files
import java.nio.file.Path

/** Runs one detector over one test file in [root], next to the production files that a test passes, without Git. */
class Detection(
    private val root: Path,
    private val config: Config = Config.EMPTY
) {
    /** The lines of the findings that [detector] reports in the test file [path] with [text]. */
    fun lines(
        detector: Detector,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<Int> = issues(detector, path, text, production).map { it.line }

    /** The findings of [detector] in the test file [path] with [text]. */
    fun issues(
        detector: Detector,
        path: String,
        text: String,
        production: Map<String, String> = emptyMap()
    ): List<DetectorIssue> {
        (production + (path to text)).forEach { [file, content] ->
            val target = root.resolve(file)
            Files.createDirectories(target.parent)
            Files.writeString(target, content)
        }
        val context = ScanContext(root, config, TestFiles(root, config), emptyList(), production.keys.toList() + path)
        return detector.detect(SourceFile(path, Languages.of(path) { text }!!, text), context)
    }
}
