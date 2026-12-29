package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path

/**
 * Decides which files of the repository at [root] are tests, by the test patterns of the language adapters. It skips
 * files that match a glob for the generated files of an adapter ([isGenerated]). In the configuration,
 * `[tests] include` adds globs for the files of a language with test patterns, and the entries of `[tests] exclude`
 * that give a reason remove files. [adapterOf] gives the language of a path, by default that of the file on disk.
 */
class TestFiles(
    root: Path,
    config: Config,
    private val languages: List<LanguageAdapter> = Languages.all,
    private val adapterOf: (String) -> LanguageAdapter? = { Languages.of(root, it, languages) }
) {
    /** An entry of `[tests] exclude`: the glob [path] and the [reason] why `scan-tests` leaves its files out. */
    data class Exclusion(
        val path: String,
        /** The reason, or null for an entry without one, which excludes nothing. */
        val reason: String?
    )

    private val included = config.strings("tests.include").orEmpty()
    private val excluded = exclusions(config).filter { it.reason != null }.map { it.path }
    private val include = included.map(::Glob)
    private val exclude = excluded.map(::Glob)

    /** The language of [path] if it is a test file that `scan-tests` reads, including through `include`, or null. */
    fun languageOf(path: String): LanguageAdapter? {
        val language = adapterOf(path)?.takeIf { it.testPatterns.isNotEmpty() } ?: return null
        return language.takeIf { test(language, path) && !isExcluded(path) && !isGenerated(language, path) }
    }

    fun isTest(path: String): Boolean = languageOf(path) != null

    /**
     * Each glob of `[tests] include` and `[tests] exclude` after its key that matches none of [files] that can be a
     * test or a support file, and that therefore has no effect.
     */
    fun unmatched(files: List<String>): List<Pair<String, String>> =
        (included.map { INCLUDE to it } + excluded.map { EXCLUDE to it }).filter { [_, path] ->
            val glob = Glob(path)
            files.none { file ->
                val language = if (glob.matches(file)) adapterOf(file) else null
                language?.testPatterns.orEmpty().isNotEmpty() && !isProduction(file)
            }
        }

    /**
     * Whether [path] can be a stub script among the support files: a file without an extension in a test directory
     * ([inTestDirectory]).
     */
    fun mayBeSupport(path: String): Boolean =
        '.' !in path.substringAfterLast('/') && inTestDirectory(path) && !isExcluded(path)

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
            ?.takeIf { it.testPatterns.isNotEmpty() && mayBeSupport(path) && !isGenerated(it, path) }

    /**
     * Whether [path] is a production file in a language that `scan-tests` reads: a source file that is neither a test
     * nor a support file. A fixture or a helper in a directory `test`, `e2e`, or `testdata` is a support file. A
     * directory with a name that starts with a dot, such as `.github` or `.cursor`, holds tools, not production code.
     */
    fun isProduction(path: String): Boolean = production(path) != null

    /** The language of [path] if it is a production file, as [isProduction] decides, or null. */
    fun production(path: String): LanguageAdapter? {
        val language = adapterOf(path) ?: return null
        return language.takeIf { !test(language, path) && !inSupportDirectory(path) && !isGenerated(language, path) }
    }

    private fun test(
        language: LanguageAdapter,
        path: String
    ): Boolean = language.testPatterns.any { it.containsMatchIn(path) } || include.any { it.matches(path) }

    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    /** Whether [language] declares [path] as generated. */
    fun isGenerated(
        language: LanguageAdapter,
        path: String
    ): Boolean = generated.getOrPut(language) { language.generated.map(::Glob) }.any { it.matches(path) }

    /** Whether one of the languages declares [path] as generated, whatever the language of the path. */
    fun isGenerated(path: String): Boolean = languages.any { isGenerated(it, path) }

    companion object {
        /** The keys of `[tests]` with the globs that add test files and that leave files out. */
        const val INCLUDE = "include"
        const val EXCLUDE = "exclude"

        /**
         * The entries of `[tests] exclude` in [config], each in the form `{ path = "<glob>", reason = "<reason>" }`. A
         * plain glob or an entry without a reason gets no [Exclusion.reason].
         */
        fun exclusions(config: Config): List<Exclusion> =
            config.tables("tests.exclude", plain = "path").map { entry ->
                val path = entry.string("path")?.trim().orEmpty()
                val reason = entry.string("reason")?.trim()
                Exclusion(path, reason?.takeIf { path.isNotEmpty() && Reasons.given(it) })
            }

        /**
         * Whether [path] lies in a directory without production code: a test directory ([inTestDirectory]), or a tool
         * directory with a name that starts with a dot, such as `.github`, outside a production source set.
         */
        fun inSupportDirectory(path: String): Boolean =
            inTestDirectory(path) || outsideSourceSet(path).any { it.startsWith(".") }

        /**
         * Whether [path] lies below a test directory, such as `test`, `fixtures`, or `spec`, outside a production
         * source set ([outsideSourceSet]). `scan-tests` and the rule categories of a review share these directories.
         */
        fun inTestDirectory(path: String): Boolean = outsideSourceSet(path).any { it in TEST_DIRECTORIES }

        /**
         * Whether [path] lies below a test directory other than `spec` and `specs`, whose names also stand for a folder
         * of specifications, so that each file below it is a test, a helper, or test data ([inTestDirectory]).
         */
        fun inTestDataDirectory(path: String): Boolean =
            outsideSourceSet(path).any { it in TEST_DIRECTORIES && it !in SPECIFICATIONS }

        /**
         * The directories of [path] down to its production source set, such as `src/main` or `src/commonMain`, or all
         * of them outside one. A directory below the source set, such as the package `tests`, holds production code.
         */
        fun outsideSourceSet(path: String): List<String> {
            val directories = path.split('/').dropLast(1)
            val sourceSet =
                directories.zipWithNext().indexOfFirst { [parent, name] ->
                    parent == SOURCES && SOURCE_SET.matches(name)
                }
            return if (sourceSet < 0) directories else directories.take(sourceSet + 2)
        }

        private val TEST_DIRECTORIES =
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
        private val SPECIFICATIONS = setOf("spec", "specs")

        private const val SOURCES = "src"
        private val SOURCE_SET = Regex("""main|[a-z][A-Za-z0-9]*Main""")
    }
}
