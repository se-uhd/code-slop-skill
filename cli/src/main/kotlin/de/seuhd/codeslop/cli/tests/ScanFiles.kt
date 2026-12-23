package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The files that a scan reads: the test files, the files that a test loads, and the data files. `scan-tests --list`
 * prints them, and the hooks pick the test files of a change from them.
 */
class ScanFiles internal constructor(
    private val context: ScanContext,
    private val testFiles: TestFiles,
    private val support: SupportFiles,
    private val languages: List<LanguageAdapter>
) {
    /** The test files among [paths], or all test files of the repository when [paths] is null. */
    fun tests(paths: List<String>?): List<String> = (paths ?: context.repositoryFiles).filter(testFiles::isTest)

    /**
     * The files among [paths], or in the whole repository when [paths] is null, that `scan-tests` checks with the test
     * rules: the test files and the files that a test loads, such as `tests/helper.bash`.
     */
    fun scanned(paths: List<String>?): List<String> {
        val tests = tests(paths)
        val read =
            tests.filter { paths == null && !context.link(it) }.mapNotNull { path ->
                context.read(path)?.let { SourceFile(path, testFiles.languageOf(path)!!, it) }
            }
        return (tests + support.loaded(paths, read).map { it.file.path }).distinct()
    }

    /**
     * The data files among [paths], or in the whole repository when [paths] is null, that a production file names or
     * `[tests] data` lists. Their values count as production text.
     */
    fun data(paths: List<String>?): List<String> {
        val named = paths?.toSet()
        return languages
            .flatMap { context.data.of(context.production(it.id)) }
            .filter { named == null || it in named }
            .distinct()
            .sorted()
    }
}
