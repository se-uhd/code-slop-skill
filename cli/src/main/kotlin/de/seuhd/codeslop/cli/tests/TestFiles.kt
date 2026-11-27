package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Glob

/**
 * Decides which files of a repository are tests, by the patterns of the language adapters, and skips the files that an
 * adapter declares as generated. The table `[tests]` of the configuration adds globs with `include` and removes files
 * with `exclude`.
 */
class TestFiles(
    config: Config,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    private val include = config.strings("tests.include").orEmpty().map(::Glob)
    private val exclude = config.strings("tests.exclude").orEmpty().map(::Glob)

    /** The language of [path] if it is a test file that the scanner reads, or null. */
    fun languageOf(path: String): LanguageAdapter? {
        val language = Languages.of(path, languages) ?: return null
        val test = language.testPatterns.any { it.containsMatchIn(path) } || include.any { it.matches(path) }
        return language.takeIf { test && exclude.none { it.matches(path) } && !isGenerated(language, path) }
    }

    fun isTest(path: String): Boolean = languageOf(path) != null

    /**
     * Whether [path] is a production file of a language that the scanner reads: a source that is no test and no
     * support of the tests. A fixture or a helper in a directory `test`, `e2e`, or `testdata` supports the tests.
     */
    fun isProduction(path: String): Boolean {
        val language = Languages.of(path, languages) ?: return false
        val test = language.testPatterns.any { it.containsMatchIn(path) } || include.any { it.matches(path) }
        val support = path.split('/').dropLast(1).any { it in SUPPORT }
        return !test && !support && !isGenerated(language, path)
    }

    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    private fun isGenerated(
        language: LanguageAdapter,
        path: String
    ): Boolean = generated.getOrPut(language) { language.generated.map(::Glob) }.any { it.matches(path) }

    /** Whether one of the languages declares [path] as generated, whatever the language of the path. */
    fun isGenerated(path: String): Boolean = languages.any { isGenerated(it, path) }

    private companion object {
        /** The directories of the fixtures and helpers of tests in the languages that the adapters cover. */
        private val SUPPORT =
            setOf(
                "test",
                "tests",
                "__tests__",
                "__mocks__",
                "__fixtures__",
                "e2e",
                "testdata",
                "fixtures",
                "testutil",
                "testutils",
                "testhelpers",
                "mocks",
                "spec",
                "specs"
            )
    }
}
