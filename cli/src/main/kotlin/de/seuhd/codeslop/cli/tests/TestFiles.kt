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

    /** Whether [path] is a production file of a language that the scanner reads, which is a source but no test. */
    fun isProduction(path: String): Boolean {
        val language = Languages.of(path, languages) ?: return false
        val test = language.testPatterns.any { it.containsMatchIn(path) } || include.any { it.matches(path) }
        return !test && !isGenerated(language, path)
    }

    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    private fun isGenerated(
        language: LanguageAdapter,
        path: String
    ): Boolean = generated.getOrPut(language) { language.generated.map(::Glob) }.any { it.matches(path) }

    /** Whether one of the languages declares [path] as generated, whatever the language of the path. */
    fun isGenerated(path: String): Boolean = languages.any { isGenerated(it, path) }
}
