package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path

/**
 * Decides which files of the repository at [root] are tests, by the test patterns of the language adapters. It skips
 * files that match a glob for the generated files of an adapter ([isGenerated]). In the configuration,
 * `[tests] include` adds globs, and the entries of `[tests] exclude` that give a reason remove files.
 */
class TestFiles(
    private val root: Path,
    config: Config,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    /** An entry of `[tests] exclude`: the glob [path] and the [reason] why the scanner leaves its files out. */
    data class Exclusion(
        val path: String,
        /** The reason of at least two words, or null for an entry without one, which excludes nothing. */
        val reason: String?
    )

    private val include = config.strings("tests.include").orEmpty().map(::Glob)
    private val exclude = exclusions(config).filter { it.reason != null }.map { Glob(it.path) }

    /** The language of [path] if it is a test file that the scanner reads, including through `include`, or null. */
    fun languageOf(path: String): LanguageAdapter? {
        val language = Languages.of(root, path, languages)?.takeIf { it.scanned } ?: return null
        return language.takeIf { test(language, path) && !isExcluded(path) && !isGenerated(language, path) }
    }

    fun isTest(path: String): Boolean = languageOf(path) != null

    /** Whether [path] can be a stub script among the support files: a file without an extension in a test directory. */
    fun mayBeSupport(path: String): Boolean =
        '.' !in path.substringAfterLast('/') && SUPPORT_DIRECTORY.containsMatchIn(path) && !isExcluded(path)

    /** Whether an entry of `[tests] exclude` with a reason matches [path]. */
    fun isExcluded(path: String): Boolean = exclude.firstOrNull { it.matches(path) } != null

    /**
     * The language of the stub script [path], from the interpreter in the first line of its [text], or null. Such a
     * script has no extension and lies in a test directory.
     */
    fun supportOf(
        path: String,
        text: String
    ): LanguageAdapter? =
        Languages
            .of(path, languages) { text }
            ?.takeIf { it.scanned && mayBeSupport(path) && !isGenerated(it, path) }

    /**
     * Whether [path] is a production file in a language that the scanner reads: a source file that is neither a test
     * nor a support file. A fixture or a helper in a directory `test`, `e2e`, or `testdata` is a support file. A
     * directory with a name that starts with a dot, such as `.github` or `.cursor`, holds tools, not production code.
     */
    fun isProduction(path: String): Boolean = production(path) != null

    /** The language of [path] if it is a production file, as [isProduction] decides, or null. */
    fun production(path: String): LanguageAdapter? {
        val language = Languages.of(root, path, languages) ?: return null
        return language.takeIf { !test(language, path) && !inSupportDirectory(path) && !isGenerated(language, path) }
    }

    private fun test(
        language: LanguageAdapter,
        path: String
    ): Boolean = language.testPatterns.any { it.containsMatchIn(path) } || include.any { it.matches(path) }

    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    private fun isGenerated(
        language: LanguageAdapter,
        path: String
    ): Boolean = generated.getOrPut(language) { language.generated.map(::Glob) }.any { it.matches(path) }

    /** Whether one of the languages declares [path] as generated, whatever the language of the path. */
    fun isGenerated(path: String): Boolean = languages.any { isGenerated(it, path) }

    companion object {
        /**
         * The entries of `[tests] exclude` in [config], each in the form `{ path = "<glob>", reason = "<reason>" }`. A
         * plain glob or an entry without a reason of at least two words gets no [Exclusion.reason].
         */
        fun exclusions(config: Config): List<Exclusion> =
            (config.value("tests.exclude") as? List<*>).orEmpty().map { entry ->
                val table = entry as? Map<*, *>
                val path = if (table == null) entry.toString() else (table["path"] as? String)?.trim().orEmpty()
                val reason = (table?.get("reason") as? String)?.trim()
                Exclusion(path, reason?.takeIf { path.isNotEmpty() && Decisions.reasoned(it) })
            }

        /**
         * Whether [path] lies in a directory without production code: a test directory, such as `test` or `fixtures`,
         * or a tool directory with a name that starts with a dot, such as `.github`.
         */
        fun inSupportDirectory(path: String): Boolean =
            path.split('/').dropLast(1).any { it in SUPPORT || it.startsWith(".") }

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

        private val SUPPORT_DIRECTORY = Regex(SUPPORT.joinToString("|", "(?:^|/)(?:", ")/"))
    }
}
