package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The support files of the tests in the repository: each stub script that [TestFiles.supportOf] takes, and each file
 * that a scanned test loads ([TestFunctions.loaded]). Such a file is a fake that a test of TypeScript imports by a
 * relative path, such as `test/fake-tmux.ts`, or the helper of `load helper` in bats. A loaded support file has the
 * language of the test and is neither a test nor production code. A generated file is no support file.
 */
class SupportFiles(
    private val testFiles: TestFiles,
    private val context: ScanContext
) {
    /** The support files among [paths], or among the files of the repository when [paths] is null, and of [tests]. */
    fun of(
        paths: List<String>?,
        tests: List<SourceFile>
    ): List<SourceFile> {
        val stubs = (paths ?: context.repositoryFiles).filter { testFiles.mayBeSupport(it) && !context.link(it) }
        return (stubs.map { it to null } + loaded(tests)).mapNotNull { (path, language) ->
            context.read(path)?.takeIf { !Scanner.generated(it) }?.let { text ->
                (language ?: testFiles.supportOf(path, text))?.let { SourceFile(path, it, text) }
            }
        }
    }

    private fun loaded(tests: List<SourceFile>): List<Pair<String, LanguageAdapter?>> {
        val listed = tests.map { it.path }.toSet()
        return tests
            .flatMap { test -> context.functions.loaded(test).map { it to test.language } }
            .filter { (path, language) ->
                path !in listed && !testFiles.isTest(path) && !context.link(path) &&
                    path.substringAfterLast('.') in language.extensions
            }.distinctBy { it.first }
    }
}
