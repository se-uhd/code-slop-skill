package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.PathArguments
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * The command `scan-tests`. It scans the given test files, or all test files, and prints the errors, and with
 * `--warnings` also the warnings. With `--list`, it prints the files that the scan reads instead of scanning them.
 * [BaselineCommands] writes and checks the baseline.
 */
class ScanTestsCommand(
    private val root: Path,
    config: Config,
    private val out: PrintStream,
    private val err: PrintStream
) {
    private val scanner = Scanner(root, config)

    /** `scan-tests`: scans the test files below [arguments], or all, and with [warnings] prints the warnings too. */
    fun scan(
        arguments: List<String>,
        warnings: Boolean
    ): Int {
        val paths = paths(arguments)
        val result = scanner.scan(paths)
        val missing = missing(paths.orEmpty())
        val check = TestScanCheck.toResult(result) + CheckResult(failures = result.unread + missing)
        check.issues.forEach { err.println(it) }
        check.failures.forEach { err.println(it) }
        check.notes.forEach { out.println(it) }
        if (paths != null && result.files == 0 && missing.isEmpty()) out.println(scanner.noTestFile)
        if (warnings) result.candidates.forEach { out.println(it) }
        if (result.tolerated.isNotEmpty()) {
            out.println(
                row(TOLERATED, "tolerates ${result.tolerated.size} of the errors of the scan.", scanner.baselinePath)
            )
        }
        return check.exitCode
    }

    /**
     * `scan-tests --list`: prints a row of each test file, each support file, and each data file below [arguments], or
     * of all.
     */
    fun list(arguments: List<String>): Int {
        val paths = paths(arguments)
        val tests = scanner.files.tests(paths).toSet()
        scanner.files.scanned(paths).forEach { out.println(row(if (it in tests) TEST_FILE else SUPPORT_FILE, it)) }
        scanner.files.data(paths).forEach { out.println(row(DATA_FILE, it)) }
        return CheckResult.EXIT_CLEAN
    }

    private fun paths(arguments: List<String>): List<String>? =
        PathArguments.files(root, arguments.map { relative(it) })

    private fun missing(paths: List<String>): List<String> =
        (paths - scanner.files.tests(paths).toSet())
            .filterNot { Files.exists(root.resolve(it), LinkOption.NOFOLLOW_LINKS) }
            .map { row(MISSING_FILE, "cannot read the file", it) }

    private fun relative(path: String): String {
        val absolute = Path.of(path).toAbsolutePath().normalize()
        val real = runCatching { absolute.parent.toRealPath().resolve(absolute.fileName) }.getOrDefault(absolute)
        return if (real.startsWith(root)) root.relativize(real).toString() else path
    }

    private companion object {
        const val TOLERATED = "tolerated-error-count"
        const val MISSING_FILE = "missing-file"
        const val TEST_FILE = "test-file"
        const val SUPPORT_FILE = "support-file"
        const val DATA_FILE = "data-file"
    }
}
