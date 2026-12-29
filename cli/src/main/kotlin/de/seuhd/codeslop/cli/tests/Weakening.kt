package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.GitTree
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import java.io.IOException
import java.nio.file.Path

/**
 * `workaround` in diff mode: what a change since the [tree] weakens in the paths given to [issues], relative to [root]
 * (ADR 034): fewer assertions or more skips in its test files together, a deleted test file, and a lower or removed
 * threshold ([Thresholds]) of a build file. The `[diff]` tables of the [profiles] that apply define the syntax. A call
 * of a test function with an assertion in its body counts as an assertion ([TestFunctions]), and a [SkipDetector]
 * decides whether a skip gives a reason. [BaselineGuard] checks the baseline.
 */
class Weakening(
    private val root: Path,
    private val config: Config,
    private val tree: GitTree,
    profiles: List<Profile> = Profile.bundled,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    private class Counts(
        val before: Int,
        val after: Int
    )

    private class TestChange(
        val path: String,
        val added: Boolean,
        val deleted: Boolean,
        val assertions: Counts,
        val skips: Counts
    )

    private val vendored by lazy { VendoredCopy.of(root, config, BuildVersion.CURRENT) }
    private val testFiles = TestFiles(root, config, languages)
    private val profiles = profiles.filter { it.kind == Profile.TESTS }

    private val context by lazy {
        ScanContext(root, config, testFiles, this.profiles, languages = languages) { vendored?.isCopy(it) == true }
    }
    private val buildFiles = BuildFiles(this.profiles)
    private val syntax by lazy { TestSyntax(context, testFiles, this.profiles) }
    private val baseFiles =
        TestFiles(root, config, languages) { path -> Languages.of(path, languages) { baseText(path) } }
    private val baseFunctions by lazy {
        TestFunctions(testFiles, { tree.paths }, { path, language ->
            tree.bytes(path, strict = true)?.let { SourceFile(path, language, it.toString(Charsets.UTF_8)) }
        }) { vendored?.isCopy(it) == true }
    }

    /**
     * The findings of [paths], which the check compares together, and one of the kind [FAILED] for each file that it
     * cannot compare. A path that the base holds and the working tree lacks names a deleted file.
     */
    fun issues(paths: List<String>): List<Issue> {
        val changed = paths.distinct().sorted()
        val deleted = changed.filter { it in tree && !context.exists(it) }.toSet()
        val failed = mutableListOf<Issue>()
        val tests = mutableListOf<TestChange>()
        val builds = mutableListOf<Thresholds>()
        for (path in changed) {
            try {
                val language = (if (path in deleted) baseFiles else testFiles).languageOf(path)
                when {
                    language != null -> test(path, language, path in deleted)?.let { tests += it }
                    path in buildFiles -> build(path, path in deleted)?.let { builds += it }
                }
            } catch (failure: IllegalStateException) {
                failed += failed(path, failure)
            } catch (failure: IOException) {
                failed += failed(path, failure)
            }
        }
        val removesCode = deleted.any { it !in buildFiles && baseFiles.production(it)?.sourceCode == true }
        val lowered = builds.filterNot { removesCode && it.path in deleted }.flatMap { lowered(it, builds) }
        val issues = listOf(failed, fewerAssertions(tests, removesCode), moreSkips(tests), lowered).flatten()
        return issues.sortedBy { it.path }
    }

    /**
     * Whether the comparison can read the content of the file at [path]: a build file, a test file, a helper that a
     * test loads, or a file without an extension in a language, such as a script.
     */
    fun compares(path: String): Boolean {
        val language = Languages.of(root, path, languages)
        val script = '.' !in path.substringAfterLast('/')
        val tested = language?.takeIf { it.testPatterns.isNotEmpty() && !testFiles.isProduction(path) }
        val loaded = tested?.let { testFiles.isGenerated(it, path) } == false
        return path in buildFiles || loaded || (script && language != null)
    }

    private fun failed(
        path: String,
        cause: Exception
    ): Issue = Issue(path, null, "$RULE cannot compare it: ${cause.message ?: cause}. $BY_HAND", kind = FAILED)

    // ADR-034 a deleted test file does not count when the change also deletes production code or adds a test file
    private fun fewerAssertions(
        tests: List<TestChange>,
        removesCode: Boolean
    ): List<Issue> {
        val exempt = removesCode || tests.any { it.added }
        val counted = tests.filterNot { it.deleted && exempt }
        if (counted.sumOf { it.assertions.after } >= counted.sumOf { it.assertions.before }) return emptyList()
        return counted.filter { it.assertions.after < it.assertions.before }.map { test ->
            val before = test.assertions.before
            if (test.deleted) {
                val message =
                    "The change lowers the number of assertions from $before to 0, because it deletes the test file. " +
                        "It deletes no production code and adds no test file. Restore the tests."
                Issue(test.path, null, message, kind = DELETED_TEST)
            } else {
                val message =
                    "The change lowers the number of assertions from $before to ${test.assertions.after}, and the " +
                        "changed test files together have fewer than before. Restore the checks."
                Issue(test.path, null, message, kind = FEWER_ASSERTIONS)
            }
        }
    }

    // ADR-034 a skip in a new test file turns off no earlier test
    private fun moreSkips(tests: List<TestChange>): List<Issue> {
        val counted = tests.filterNot { it.added }
        if (counted.sumOf { it.skips.after } <= counted.sumOf { it.skips.before }) return emptyList()
        return counted.filter { it.skips.after > it.skips.before }.map { test ->
            val message =
                "The change raises the number of skips without a reason that scan-tests accepts from " +
                    "${test.skips.before} to ${test.skips.after}. Fix the test instead of skipping it, or give the " +
                    "skip its reason."
            Issue(test.path, null, message, kind = MORE_SKIPS)
        }
    }

    // ADR-034 a threshold that another build file of the change takes over is not removed
    private fun lowered(
        build: Thresholds,
        builds: List<Thresholds>
    ): List<Issue> =
        build.lowered
            .filterNot { threshold -> threshold.to == null && builds.any { it.gains(threshold.key, threshold.from) } }
            .map { threshold ->
                val message =
                    if (threshold.to == null) {
                        "The change removes ${threshold.name}, which was ${threshold.from}. Restore the threshold."
                    } else {
                        "The change lowers ${threshold.name} from ${threshold.from} to ${threshold.to}."
                    }
                Issue(build.path, null, message, kind = LOWERED_THRESHOLD)
            }

    // ADR-034 null when a symbolic link stands at the path before or after the change
    private fun <T : Any> versions(
        path: String,
        deleted: Boolean,
        compare: (old: String?, current: String?) -> T
    ): T? {
        val old = tree.bytes(path, strict = true)?.toString(Charsets.UTF_8)
        val current = context.read(path, strict = true)
        val linked = (old == null && path in tree) || (current == null && !deleted)
        return if (linked) null else compare(old, current)
    }

    private fun test(
        path: String,
        language: LanguageAdapter,
        deleted: Boolean
    ): TestChange? =
        versions(path, deleted) { old, current ->
            val before = old?.let { SourceFile(path, language, it) }
            val after = current?.let { SourceFile(path, language, it) }
            val applying =
                profiles.filter { profile ->
                    listOfNotNull(before, after).any { context.applies(profile.id, it) }
                }
            TestChange(
                path,
                added = before == null,
                deleted,
                Counts(
                    before?.let { syntax.assertions(applying, it, baseFunctions) } ?: 0,
                    after?.let { syntax.assertions(applying, it, context.functions) } ?: 0
                ),
                Counts(
                    before?.let { syntax.skips(applying, it) } ?: 0,
                    after?.let { syntax.skips(applying, it) } ?: 0
                )
            )
        }

    private fun build(
        path: String,
        deleted: Boolean
    ): Thresholds? =
        versions(path, deleted) { old, current ->
            Thresholds(
                path,
                buildFiles.thresholds(path, old.orEmpty()),
                buildFiles.thresholds(path, current.orEmpty())
            )
        }

    private fun baseText(path: String): String? = tree.bytes(path)?.toString(Charsets.UTF_8)

    companion object {
        const val RULE = "workaround"

        /** The kind of a finding for a file that the check cannot compare, or for a failed comparison. */
        const val FAILED = "failed-comparison"

        /** The advice after a comparison that failed. */
        const val BY_HAND = "Check by hand whether the change weakens the tests."
        private const val FEWER_ASSERTIONS = "fewer-assertions"
        private const val DELETED_TEST = "deleted-test-file"
        private const val MORE_SKIPS = "more-skipped-tests"
        private const val LOWERED_THRESHOLD = "lowered-threshold"
    }
}
