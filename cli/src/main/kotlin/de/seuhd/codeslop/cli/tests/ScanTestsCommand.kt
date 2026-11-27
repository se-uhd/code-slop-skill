package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.detectors.common.Follows
import de.seuhd.codeslop.cli.util.Git
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The subcommand `scan-tests`. Without an option, it scans the given test files, or every test file, and prints the
 * errors. The options print the candidates, maintain the baseline, or update the hashes of `code-slop: follows`.
 */
class ScanTestsCommand(
    private val root: Path,
    private val config: Config,
    private val out: PrintStream,
    private val err: PrintStream
) {
    private val scanner = Scanner(root, config)
    private val baselineFile = root.resolve(scanner.baselinePath)

    fun run(options: Options): Int {
        val paths = options.positional.map { relative(it) }.ifEmpty { null }
        return when {
            options.flag("--create-baseline") -> createBaseline()

            options.flag("--update-baseline") -> updateBaseline()

            options.value(
                "--check-baseline-against"
            ) != null -> checkBaseline(options.value("--check-baseline-against")!!)

            options.flag("--update-follows") -> updateFollows(paths)

            else -> scan(paths, options.flag("--candidates"))
        }
    }

    private fun scan(
        paths: List<String>?,
        candidates: Boolean
    ): Int {
        val result = scanner.scan(paths)
        val check = TestScanCheck.toResult(result)
        check.violations.forEach { err.println(it) }
        check.failures.forEach { err.println(it) }
        if (candidates) result.candidates.forEach { out.println(it) }
        if (result.tolerated.isNotEmpty()) {
            out.println("${result.tolerated.size} errors are tolerated by ${scanner.baselinePath}.")
        }
        return check.exitCode
    }

    private fun createBaseline(): Int {
        if (Files.exists(baselineFile)) {
            err.println("${scanner.baselinePath} exists. Use --update-baseline, which only lowers the counts.")
            return CheckResult.EXIT_VIOLATIONS
        }
        Baseline(scanner.counts()).write(baselineFile)
        out.println("Wrote ${scanner.baselinePath}.")
        return CheckResult.EXIT_CLEAN
    }

    private fun updateBaseline(): Int {
        val old = Baseline.read(baselineFile)
        val counts = scanner.counts()
        val raised = counts.filter { (key, count) -> count > old.allowed(key) }
        if (raised.isNotEmpty()) {
            raised.forEach { (key, count) ->
                err.println("${key.path}: [${key.rule}] $count errors, the baseline allows ${old.allowed(key)}.")
            }
            err.println("The baseline only falls. Fix the new errors, or allow each one with a reason.")
            return CheckResult.EXIT_VIOLATIONS
        }
        Baseline(old.counts.mapValues { (key, _) -> counts[key] ?: 0 }).write(baselineFile)
        out.println("Updated ${scanner.baselinePath}.")
        return CheckResult.EXIT_CLEAN
    }

    private fun checkBaseline(revision: String): Int {
        val text = Git.run(root, "show", "$revision:${scanner.baselinePath}")
        if (text == null) {
            out.println("$revision has no ${scanner.baselinePath}, so there is nothing to compare.")
            return CheckResult.EXIT_CLEAN
        }
        val old = Baseline.parse(text)
        val raised = Baseline.read(baselineFile).counts.filter { (key, count) -> count > old.allowed(key) }
        raised.forEach { (key, count) ->
            err.println(
                "${scanner.baselinePath}: allows $count of ${key.rule} in ${key.path}, $revision ${old.allowed(key)}."
            )
        }
        return if (raised.isEmpty()) CheckResult.EXIT_CLEAN else CheckResult.EXIT_VIOLATIONS
    }

    private fun updateFollows(paths: List<String>?): Int {
        val context = ScanContext(root, config, TestFiles(config), emptyList())
        var changed = 0
        for (path in scanner.testFiles(paths)) {
            val text = context.read(path) ?: continue
            val file = SourceFile(path, TestFiles(config).languageOf(path)!!, text)
            var updated = text
            for (reference in Follows.references(file).sortedByDescending { it.range.first }) {
                val hash = Follows.hash(context, reference.path, reference.symbol) ?: continue
                val symbol =
                    if (reference.symbol.any {
                            it.isWhitespace()
                        }
                    ) {
                        "\"${reference.symbol}\""
                    } else {
                        reference.symbol
                    }
                val directive = "code-slop: follows ${reference.path}#$symbol sha256:$hash"
                updated = updated.replaceRange(reference.range, directive)
            }
            if (updated != text) {
                Files.writeString(root.resolve(path), updated)
                changed++
            }
        }
        out.println("Updated $changed files.")
        return CheckResult.EXIT_CLEAN
    }

    private fun relative(path: String): String {
        val absolute = Path.of(path).toAbsolutePath().normalize()
        return if (absolute.startsWith(root)) root.relativize(absolute).toString() else path
    }
}
