package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * A2 in diff mode: what a change since [base] weakens in [paths], relative to [root]. A test file with fewer assertions
 * or more skips, a build file with a lower threshold, and a baseline that allows more than at [base] each give a
 * violation. The Stop hook compares the files that a session touched with the HEAD at the start of the session.
 */
class Weakening(
    private val root: Path,
    private val config: Config,
    private val base: String
) {
    private val testFiles = TestFiles(config)
    private val baselinePath = config.string("tests.baseline") ?: Baseline.DEFAULT_PATH

    fun violations(paths: List<String>): List<Violation> =
        paths.distinct().sorted().flatMap { path ->
            when {
                path == baselinePath -> baseline()
                testFiles.isTest(path) -> test(path)
                BUILD_FILE.containsMatchIn(path.substringAfterLast('/')) -> thresholds(path)
                else -> emptyList()
            }
        }

    /** The baseline: a count above the one at [base], or an entry that [base] does not have. */
    fun baseline(): List<Violation> {
        val file = runCatching { RepositoryPaths.resolve(root, baselinePath, "[tests] baseline") }.getOrNull()
        val current = file?.takeIf { Files.isRegularFile(it) }?.let(Baseline::read) ?: return emptyList()
        val old = old(baselinePath)?.let(Baseline::parse) ?: Baseline(emptyMap())
        return current.counts.filter { (key, count) -> count > old.allowed(key) }.map { (key, count) ->
            val message =
                "[$RULE] The change lets the baseline allow $count of ${key.rule} in ${key.path}, " +
                    "$base ${old.allowed(key)}. Fix the tests instead of raising the baseline."
            Violation(baselinePath, null, message)
        }
    }

    private fun test(path: String): List<Violation> {
        val language = testFiles.languageOf(path)
        val old = old(path)
        val current = current(path)
        if (language == null || old == null || current == null) return emptyList()
        val before = SourceFile(path, language, old).code
        val after = SourceFile(path, language, current).code
        val assertions = ASSERTION.findAll(before).count() - ASSERTION.findAll(after).count()
        val skips = SKIP.findAll(after).count() - SKIP.findAll(before).count()
        return listOfNotNull(
            Violation(path, null, "[$RULE] The change removes $assertions assertions. Restore the checks.")
                .takeIf { assertions > 0 },
            Violation(path, null, "[$RULE] The change adds $skips skips. Fix the test instead of skipping it.")
                .takeIf { skips > 0 }
        )
    }

    private fun thresholds(path: String): List<Violation> {
        val old = old(path)
        val current = current(path)
        if (old == null || current == null) return emptyList()
        val before = numbers(old)
        val after = numbers(current)
        return after.filter { (key, value) -> before[key]?.let { value < it } == true }.map { (key, value) ->
            Violation(path, null, "[$RULE] The change lowers $key from ${before[key]} to $value.")
        }
    }

    /** The numbers of the lines that name a threshold, a minimum, or a coverage, by their name and occurrence. */
    private fun numbers(text: String): Map<String, Double> =
        text
            .lines()
            .mapNotNull { line -> THRESHOLD.find(line) }
            .groupBy { it.groupValues[1] }
            .flatMap { (name, matches) ->
                matches.mapIndexed { index, match ->
                    (if (matches.size == 1) name else "$name (${index + 1})") to match.groupValues[2].toDouble()
                }
            }.toMap()

    private fun old(path: String): String? = Git.run(root, "show", "$base:$path")

    private fun current(path: String): String? =
        runCatching { RepositoryPaths.resolve(root, path, "the changed file") }
            .getOrNull()
            ?.takeIf { Files.isRegularFile(it) }
            ?.let(Files::readString)

    companion object {
        const val RULE = "A2"
        private val ASSERTION =
            Regex(
                """\b(?:assert\w*|expect|verify|XCTAssert\w*|require\.\w+|t\.(?:Error|Errorf|Fatal|Fatalf))""" +
                    """\s*[(.{]"""
            )
        private val SKIP =
            Regex(
                """@Disabled\b|@Ignore\b|\b(?:it|test|describe)\.skip\(|\bx(?:it|describe|test)\(|\bt\.Skip\w*\(|""" +
                    """XCTSkip\w*\(|^\s*skip\b""",
                RegexOption.MULTILINE
            )
        private val BUILD_FILE =
            Regex(
                """^(?:gradle\.properties|.+\.gradle(?:\.kts)?|pom\.xml|package\.json|""" +
                    """(?:jest|vitest|vite|stryker)\.config\.\w+|\.nycrc.*|codecov\.ya?ml)$"""
            )
        private val THRESHOLD =
            Regex("""(?i)([\w."\-]*(?:threshold|minimum|coverage)[\w."\-]*)\s*[:=]\s*["']?(\d+(?:\.\d+)?)""")
    }
}
