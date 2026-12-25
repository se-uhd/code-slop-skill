package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The commands of the baseline of the test scan (ADR 005, ADR 008): `update-baseline` writes a missing baseline and
 * lowers the counts of an existing one, and `check-baseline` compares the baseline and the configuration with those of
 * a revision.
 */
class BaselineCommands(
    private val root: Path,
    private val config: Config,
    private val out: PrintStream,
    private val err: PrintStream
) {
    private val scanner = Scanner(root, config)

    /**
     * `update-baseline`: writes the baseline of the errors of the scan when no file exists at its path, and otherwise
     * lowers its counts to the errors of the scan and fails on a raised count.
     */
    fun updateBaseline(): Int =
        withBaseline { file ->
            when {
                !Files.exists(file) -> {
                    createBaseline(file)
                }

                !Baseline.isBaseline(file) -> {
                    foreignBaseline()
                }

                else -> {
                    scanner.baseline(file).let { if (it.malformed.isEmpty()) updateBaseline(file) else malformed(it) }
                }
            }
        }

    /** `check-baseline`: compares the baseline and the configuration with those of [revision] (ADR 008). */
    fun checkBaseline(revision: String): Int = withBaseline { checkBaseline(revision, it) }

    private fun withBaseline(action: (Path) -> Int): Int {
        val file =
            try {
                scanner.baselineFile()
            } catch (e: UnsafePathException) {
                err.println(row(UNSAFE_PATH, e.message))
                return CheckResult.EXIT_FAILURE
            }
        return action(file)
    }

    private fun createBaseline(baselineFile: Path): Int {
        val counts = scanner.counts()
        counts.failures.forEach(err::println)
        return if (counts.failures.isEmpty()) {
            Baseline(counts.errors).write(baselineFile)
            out.println(row(WRITTEN, "holds the error counts of the scan.", scanner.baselinePath))
            CheckResult.EXIT_CLEAN
        } else {
            CheckResult.EXIT_FAILURE
        }
    }

    private fun foreignBaseline(): Int {
        val message = "stays unchanged, because it lacks the header that update-baseline writes."
        err.println(row(FOREIGN, message, scanner.baselinePath))
        return CheckResult.EXIT_FAILURE
    }

    private fun malformed(baseline: Baseline): Int {
        baseline.problems(scanner.baselinePath).forEach(err::println)
        return CheckResult.EXIT_FAILURE
    }

    private fun updateBaseline(baselineFile: Path): Int {
        val old = scanner.baseline(baselineFile)
        val scan = scanner.counts()
        scan.failures.forEach(err::println)
        val raised = scan.errors.filter { [key, count] -> count > old.allowed(key) }
        return when {
            raised.isNotEmpty() -> {
                raised.forEach { [key, count] ->
                    val message = "$count errors of ${key.rule}, and the baseline allows ${old.allowed(key)}."
                    err.println(row(BaselineGuard.RAISED, message, key.path))
                }
                err.println(row(ADVICE, ONLY_DOWN))
                CheckResult.EXIT_ISSUES
            }

            scan.failures.isNotEmpty() -> {
                CheckResult.EXIT_FAILURE
            }

            else -> {
                Baseline(old.counts.mapValues { [key, _] -> scan.errors[key] ?: 0 }).write(baselineFile)
                out.println(row(UPDATED, "holds the lowered error counts of the scan.", scanner.baselinePath))
                CheckResult.EXIT_CLEAN
            }
        }
    }

    private fun checkBaseline(
        revision: String,
        baselineFile: Path
    ): Int {
        val commit = Git.run(root, "rev-parse", "--verify", "--quiet", "$revision^{commit}")
        if (commit == null) {
            val message = "is not a commit in this repository. Fetch it, such as with fetch-depth: 0 in CI."
            err.println(row(UNKNOWN_COMMIT, message, revision))
            return CheckResult.EXIT_FAILURE
        }
        // ADR-008 the revision keeps its baseline at the path that its own configuration sets
        val path = Renames.baselinePathAt(root, commit)
        val text = Renames.baselineAt(root, commit, path)
        val working = Baseline.read(baselineFile)
        working.problems(scanner.baselinePath).forEach(err::println)
        // ADR-008 code-slop checked nothing before the commit that sets it up, so that commit may add any baseline
        val adopted = text != null || BaselineGuard.setUp(root, commit)
        state(adopted, text, path)?.let { [kind, message] -> out.println(row(kind, message, revision)) }
        val before = Baseline.parse(text.orEmpty())
        val raised = if (adopted) working.raisesOver(before, Renames.since(root, commit)) else emptyList()
        raised.forEach { raise ->
            val entry = "${raise.count} of ${raise.key.rule} in ${raise.key.path}"
            err.println(row(BaselineGuard.RAISED, "allows $entry, $revision ${raise.allowed}.", scanner.baselinePath))
        }
        val loosened = if (adopted) Loosening.issues(root, commit, revision, config) else emptyList()
        loosened.forEach { err.println(it) }
        return when {
            raised.isNotEmpty() || loosened.isNotEmpty() -> CheckResult.EXIT_ISSUES
            working.malformed.isNotEmpty() -> CheckResult.EXIT_FAILURE
            else -> CheckResult.EXIT_CLEAN
        }
    }

    private fun state(
        adopted: Boolean,
        text: String?,
        path: String
    ): Pair<String, String>? =
        when {
            !adopted -> ADOPTION to "has no baseline or configuration: The change adopts code-slop."
            text == null -> SETUP to "sets up code-slop without $path. Its baseline does not allow an error."
            else -> null
        }

    private companion object {
        const val UNSAFE_PATH = "unsafe-path"
        const val WRITTEN = "written-baseline"
        const val UPDATED = "updated-baseline"
        const val FOREIGN = "foreign-baseline"
        const val ADVICE = "advice"
        const val ONLY_DOWN =
            "The baseline counts only go down. Fix the new errors, or suppress each one with a reason."
        const val UNKNOWN_COMMIT = "unknown-commit"
        const val ADOPTION = "adoption-of-code-slop"
        const val SETUP = "setup-without-baseline"
    }
}
