package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.GitTree
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import java.io.IOException
import java.nio.file.Path

/**
 * `workaround` in diff mode: what a change since [base] weakens in the paths given to [issues], relative
 * to [root]. A test file with fewer assertions or more skips, and a build file with a lower threshold, each give an
 * finding. The `[diff]` tables of the [profiles] that apply define the syntax of assertions, skips, and build files.
 * A call of a test function with an assertion in its body counts as an assertion ([TestFunctions]). A threshold is a
 * number with a key path that contains threshold, minimum, or coverage, or that matches `thresholds` of a profile.
 * [BaselineGuard] checks the baseline.
 */
class Weakening(
    private val root: Path,
    private val config: Config,
    base: String,
    profiles: List<Profile> = Profile.bundled,
    languages: List<LanguageAdapter> = Languages.all
) {
    private val vendored by lazy { VendoredCopy.of(root, config, BuildVersion.CURRENT) }
    private val testFiles = TestFiles(root, config, languages)
    private val profiles = profiles.filter { it.kind == Profile.TESTS }

    private val context by lazy {
        ScanContext(root, config, testFiles, this.profiles, languages = languages) { vendored?.isCopy(it) == true }
    }
    private val buildFiles =
        this.profiles
            .flatMap { it.diff.buildFiles }
            .distinct()
            .map(::Glob)
    private val thresholds = this.profiles.flatMap { it.diff.thresholds }
    private val tree = GitTree(root, base)
    private val baseFunctions by lazy {
        TestFunctions(testFiles, { tree.paths }, { path, language ->
            baseText(path)?.let { SourceFile(path, language, it) }
        }) { vendored?.isCopy(it) == true }
    }

    /** The findings of [paths]. Throws a [Failure] that names the path when the check cannot compare a file. */
    fun issues(paths: List<String>): List<Issue> =
        paths.distinct().sorted().flatMap { path ->
            try {
                when {
                    testFiles.isTest(path) -> test(path)
                    buildFiles.any { it.matches(path) } -> thresholds(path)
                    else -> emptyList()
                }
            } catch (failure: IllegalStateException) {
                throw Failure(path, failure)
            } catch (failure: IOException) {
                throw Failure(path, failure)
            }
        }

    /** A failure to compare the versions of the file at [path], such as one over the size limit, with its [cause]. */
    class Failure(
        path: String,
        cause: Exception
    ) : IllegalStateException("$path: $RULE cannot compare it: ${cause.message ?: cause}", cause)

    private fun test(path: String): List<Issue> {
        val language = testFiles.languageOf(path)
        val old = requiredBaseText(path)
        val current = requiredCurrentText(path)
        if (language == null || old == null || current == null) return emptyList()
        val before = SourceFile(path, language, old)
        val after = SourceFile(path, language, current)
        val syntax = profiles.filter { context.applies(it.id, before) || context.applies(it.id, after) }.map { it.diff }
        val assertion = union(syntax.flatMap { it.assertions })
        val skip = union(syntax.flatMap { it.skips })
        val assertionsBefore = assertions(assertion, before, baseFunctions)
        val assertionsAfter = assertions(assertion, after, context.functions)
        val [skipsBefore, skipsAfter] = count(skip, before) to count(skip, after)
        return listOfNotNull(
            Issue(
                path,
                null,
                "The change lowers the number of assertions from $assertionsBefore to $assertionsAfter. " +
                    "Restore the checks.",
                kind = FEWER_ASSERTIONS
            ).takeIf { assertionsAfter < assertionsBefore },
            Issue(
                path,
                null,
                "The change raises the number of skips from $skipsBefore to $skipsAfter. Fix the test " +
                    "instead of skipping it.",
                kind = MORE_SKIPS
            ).takeIf { skipsAfter > skipsBefore }
        )
    }

    private fun union(patterns: List<Regex>): Regex? =
        patterns
            .map { it.pattern }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { alternatives -> Regex(alternatives.joinToString("|") { "(?:$it)" }, RegexOption.MULTILINE) }

    private fun count(
        pattern: Regex?,
        file: SourceFile
    ): Int = pattern?.findAll(file.code)?.count() ?: 0

    private fun assertions(
        pattern: Regex?,
        file: SourceFile,
        functions: TestFunctions
    ): Int =
        if (pattern == null) {
            0
        } else {
            functions.count(file) { source ->
                val syntax = if (source === file) pattern else syntax(source)
                syntax
                    ?.findAll(source.code)
                    ?.map { it.range.first }
                    ?.toList()
                    .orEmpty()
            }
        }

    private fun syntax(file: SourceFile): Regex? =
        union(
            profiles
                .filter { context.applies(it.id, file, support = !testFiles.isTest(file.path)) }
                .flatMap { it.diff.assertions }
        )

    private fun thresholds(path: String): List<Issue> {
        val old = requiredBaseText(path)
        val current = requiredCurrentText(path)
        if (old == null || current == null) return emptyList()
        val before = numbers(old)
        val after = numbers(current)
        return after.filter { (key, value) -> before[key]?.let { value < it } == true }.map { (key, value) ->
            Issue(path, null, "The change lowers $key from ${before[key]} to $value.", kind = LOWERED_THRESHOLD)
        }
    }

    private fun numbers(text: String): Map<String, Double> =
        KeyPaths
            .numbers(text)
            .filter { [path, _] -> THRESHOLD.containsMatchIn(path) || thresholds.any { it.matches(path) } }
            .groupBy({ it.first }, { it.second })
            .flatMap { [path, values] ->
                values.mapIndexed { index, value -> (if (values.size == 1) path else "$path (${index + 1})") to value }
            }.toMap()

    private fun baseText(path: String): String? = tree.bytes(path)?.toString(Charsets.UTF_8)

    private fun requiredBaseText(path: String): String? = tree.bytes(path, strict = true)?.toString(Charsets.UTF_8)

    private fun requiredCurrentText(path: String): String? = context.read(path, strict = true)

    companion object {
        const val RULE = "workaround"
        private const val FEWER_ASSERTIONS = "fewer-assertions"
        private const val MORE_SKIPS = "more-skipped-tests"
        private const val LOWERED_THRESHOLD = "lowered-threshold"
        private val THRESHOLD = Regex("(?i)threshold|minimum|coverage")
    }
}
