package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.detectors.common.Follows
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.PathArguments
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The subcommand `scan-tests`. Without options, it scans the given test files, or all test files, and prints the
 * errors. `--candidates` also prints the candidates, and `--list` and `--list-data` print the test files and the data
 * files. The baseline options create, update, or check the baseline, and `--update-follows` updates the hashes in
 * `code-slop: follows` comments.
 */
class ScanTestsCommand(
    private val root: Path,
    private val config: Config,
    private val out: PrintStream,
    private val err: PrintStream
) {
    private val scanner = Scanner(root, config)

    fun run(options: Options): Int {
        val paths = PathArguments.files(root, options.positional.map { relative(it) })
        val create = options.flag("--create-baseline")
        val update = options.flag("--update-baseline")
        val revision = options.value("--check-baseline-against")
        return when {
            create || update || revision != null -> baseline(create, update, revision)
            options.flag("--update-follows") -> updateFollows(paths)
            options.flag("--list") -> CheckResult.EXIT_CLEAN.also { scanner.files.scanned(paths).forEach(out::println) }
            options.flag("--list-data") -> CheckResult.EXIT_CLEAN.also { scanner.files.data().forEach(out::println) }
            else -> scan(paths, options.flag("--candidates"))
        }
    }

    private fun baseline(
        create: Boolean,
        update: Boolean,
        revision: String?
    ): Int {
        val file =
            try {
                scanner.baselineFile()
            } catch (e: UnsafePathException) {
                err.println(e.message)
                return CheckResult.EXIT_FAILURE
            }
        return when {
            create -> createBaseline(file)
            update && Files.exists(file) && !Baseline.isBaseline(file) -> foreignBaseline()
            update -> scanner.baseline(file).let { if (it.malformed.isEmpty()) updateBaseline(file) else malformed(it) }
            else -> checkBaseline(revision.orEmpty(), file)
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
        check.notes.forEach { out.println(it) }
        if (candidates) result.candidates.forEach { out.println(it) }
        if (result.tolerated.isNotEmpty()) {
            out.println("${result.tolerated.size} errors are tolerated by ${scanner.baselinePath}.")
        }
        return check.exitCode
    }

    private fun createBaseline(baselineFile: Path): Int {
        if (Files.exists(baselineFile)) {
            err.println("${scanner.baselinePath} exists. Use --update-baseline, which only lowers the counts.")
            return CheckResult.EXIT_VIOLATIONS
        }
        Baseline(scanner.counts()).write(baselineFile)
        out.println("Wrote ${scanner.baselinePath}.")
        return CheckResult.EXIT_CLEAN
    }

    private fun foreignBaseline(): Int {
        err.println("${scanner.baselinePath} lacks the header that scan-tests writes, so it stays unchanged.")
        return CheckResult.EXIT_FAILURE
    }

    private fun malformed(baseline: Baseline): Int {
        baseline.problems(scanner.baselinePath).forEach(err::println)
        return CheckResult.EXIT_FAILURE
    }

    private fun updateBaseline(baselineFile: Path): Int {
        val old = scanner.baseline(baselineFile)
        val counts = scanner.counts()
        val raised = counts.filter { (key, count) -> count > old.allowed(key) }
        if (raised.isNotEmpty()) {
            raised.forEach { (key, count) ->
                err.println("${key.path}: [${key.rule}] $count errors, the baseline allows ${old.allowed(key)}.")
            }
            err.println("The baseline counts only go down. Fix the new errors, or exempt each one with a reason.")
            return CheckResult.EXIT_VIOLATIONS
        }
        Baseline(old.counts.mapValues { (key, _) -> counts[key] ?: 0 }).write(baselineFile)
        out.println("Updated ${scanner.baselinePath}.")
        return CheckResult.EXIT_CLEAN
    }

    private fun checkBaseline(
        revision: String,
        baselineFile: Path
    ): Int {
        val commit = Git.run(root, "rev-parse", "--verify", "--quiet", "$revision^{commit}")
        if (commit == null) {
            err.println("$revision is not a commit in this repository. Fetch it, such as with fetch-depth: 0 in CI.")
            return CheckResult.EXIT_FAILURE
        }
        // ADR-012 the revision keeps its baseline at the path that its own configuration sets
        val path = Renames.baselinePathAt(root, commit)
        val text = Git.run(root, "show", "$commit:$path")
        val working = Baseline.read(baselineFile)
        working.problems(scanner.baselinePath).forEach(err::println)
        // ADR-012 code-slop checked nothing before the commit that sets it up, so that commit may add any baseline
        val adopted = text != null || BaselineGuard.setUp(root, commit)
        state(adopted, text, path)?.let { out.println("$revision $it") }
        val before = Baseline.parse(text.orEmpty())
        val raised = if (adopted) working.raisesOver(before, Renames.since(root, commit)) else emptyList()
        raised.forEach { raise ->
            val entry = "${raise.count} of ${raise.key.rule} in ${raise.key.path}"
            err.println("${scanner.baselinePath}: allows $entry, $revision ${raise.allowed}.")
        }
        val loosened = if (adopted) Loosening.violations(root, commit, revision, config) else emptyList()
        loosened.forEach { err.println(it) }
        return when {
            raised.isNotEmpty() || loosened.isNotEmpty() -> CheckResult.EXIT_VIOLATIONS
            working.malformed.isNotEmpty() -> CheckResult.EXIT_FAILURE
            else -> CheckResult.EXIT_CLEAN
        }
    }

    private fun state(
        adopted: Boolean,
        text: String?,
        path: String
    ): String? =
        when {
            !adopted -> "has no baseline, configuration, or vendored copy: The change adopts code-slop."
            text == null -> "sets up code-slop without $path, so its baseline does not allow an error."
            else -> null
        }

    private fun updateFollows(paths: List<String>?): Int {
        val testFiles = TestFiles(root, config)
        val context = ScanContext(root, config, testFiles, emptyList())
        var changed = 0
        for (path in scanner.files.tests(paths)) {
            val text = context.read(path) ?: continue
            val file = SourceFile(path, testFiles.languageOf(path)!!, text)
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
                RepositoryPaths.write(root.resolve(path), updated)
                changed++
            }
        }
        out.println("Updated $changed files.")
        return CheckResult.EXIT_CLEAN
    }

    private fun relative(path: String): String {
        val absolute = Path.of(path).toAbsolutePath().normalize()
        val real = runCatching { absolute.parent.toRealPath().resolve(absolute.fileName) }.getOrDefault(absolute)
        return if (real.startsWith(root)) root.relativize(real).toString() else path
    }
}
