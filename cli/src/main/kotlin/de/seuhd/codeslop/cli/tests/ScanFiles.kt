package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The files that a scan reads: the test files, the files that a test loads, and the data files of the production
 * code. `scan-tests --list` and `--list-data` print them, and the hooks take the test files of a change from them.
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
     * The files among [paths] that the scanner reads with the rules of the tests: the test files, and the files that a
     * test loads, such as `tests/helper.bash`. Without [paths], those of the repository.
     */
    fun scanned(paths: List<String>?): List<String> {
        val tests = tests(paths)
        val read =
            tests.filter { paths == null && !context.link(it) }.mapNotNull { path ->
                context.read(path)?.let { SourceFile(path, testFiles.languageOf(path)!!, it) }
            }
        return (tests + support.loaded(paths, read).map { it.file.path }).distinct()
    }

    /** The data files of the production code, whose values count as production text of the tests of a language. */
    fun data(): List<String> = languages.flatMap { context.data.of(context.production(it.id)) }.distinct().sorted()
}
