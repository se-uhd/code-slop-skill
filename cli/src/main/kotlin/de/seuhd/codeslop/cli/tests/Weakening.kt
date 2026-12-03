package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * `change-weakens-test` in diff mode: what a change since [base] weakens in the paths of [violations], relative to
 * [root]. A test file with fewer assertions or more skips and a build file with a lower threshold each give a
 * violation. The syntax of the assertions, the skips, and the build files is that of the `[diff]` tables of the
 * [profiles] that apply. A call of a function of the tests whose body holds an assertion counts as an assertion
 * ([TestFunctions]). A threshold is a number whose path of keys holds threshold, minimum, or coverage, or matches
 * `thresholds` of a profile. [BaselineGuard] checks the baseline.
 */
class Weakening(
    private val root: Path,
    config: Config,
    private val base: String,
    profiles: List<Profile> = Profile.bundled,
    languages: List<LanguageAdapter> = Languages.all
) {
    private val testFiles = TestFiles(root, config, languages)
    private val profiles = profiles.filter { it.kind == Profile.TESTS }
    private val context by lazy { ScanContext(root, config, testFiles, this.profiles, languages = languages) }
    private val buildFiles =
        this.profiles
            .flatMap { it.diff.buildFiles }
            .distinct()
            .map(::Glob)
    private val thresholds = this.profiles.flatMap { it.diff.thresholds }
    private val baseFunctions by lazy {
        val paths = { Git.paths(root, "ls-tree", "-r", "--name-only", "-z", base).orEmpty() }
        TestFunctions(testFiles, paths, ::old, languages)
    }

    fun violations(paths: List<String>): List<Violation> =
        paths.distinct().sorted().flatMap { path ->
            when {
                testFiles.isTest(path) -> test(path)
                buildFiles.any { it.matches(path) } -> thresholds(path)
                else -> emptyList()
            }
        }

    private fun test(path: String): List<Violation> {
        val language = testFiles.languageOf(path)
        val old = old(path)
        val current = current(path)
        if (language == null || old == null || current == null) return emptyList()
        val before = SourceFile(path, language, old)
        val after = SourceFile(path, language, current)
        // ADR-004 the profiles that apply to either version name the syntax, so that a removed import counts as well
        val syntax = profiles.filter { context.applies(it.id, before) || context.applies(it.id, after) }.map { it.diff }
        val assertion = union(syntax.flatMap { it.assertions })
        val skip = union(syntax.flatMap { it.skips })
        val assertionsBefore = assertions(assertion, before, baseFunctions)
        val assertionsAfter = assertions(assertion, after, context.functions)
        val (skipsBefore, skipsAfter) = count(skip, before) to count(skip, after)
        return listOfNotNull(
            Violation(
                path,
                null,
                "[$RULE] The change lowers the number of assertions from $assertionsBefore to $assertionsAfter. " +
                    "Restore the checks."
            ).takeIf { assertionsAfter < assertionsBefore },
            Violation(
                path,
                null,
                "[$RULE] The change raises the number of skips from $skipsBefore to $skipsAfter. Fix the test " +
                    "instead of skipping it."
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

    private fun numbers(text: String): Map<String, Double> =
        KeyPaths
            .numbers(text)
            .filter { (path, _) -> THRESHOLD.containsMatchIn(path) || thresholds.any { it.matches(path) } }
            .groupBy({ it.first }, { it.second })
            .flatMap { (path, values) ->
                values.mapIndexed { index, value -> (if (values.size == 1) path else "$path (${index + 1})") to value }
            }.toMap()

    private fun old(path: String): String? = Git.run(root, "show", "$base:$path")

    private fun current(path: String): String? =
        runCatching { RepositoryPaths.resolve(root, path, "the changed file") }
            .getOrNull()
            ?.takeIf { Files.isRegularFile(it) }
            ?.let { String(Files.readAllBytes(it), Charsets.UTF_8) }

    companion object {
        const val RULE = "change-weakens-test"
        private val THRESHOLD = Regex("(?i)threshold|minimum|coverage")
    }
}
