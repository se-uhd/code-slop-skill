package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The support files of the tests in the repository: each stub script that [TestFiles.supportOf] takes, and each file
 * that a test loads ([TestFunctions.loaded]). A loaded file is a module that a test of TypeScript imports by a relative
 * path, such as `test/fake-tmux.ts`, or the helper of `load helper` in bats. It has the language of the test and is
 * neither a test nor production code. A generated file is no support file.
 */
class SupportFiles(
    private val testFiles: TestFiles,
    private val context: ScanContext
) {
    /** A file that tests load, with the [loaders], the test files of the repository that load it. */
    data class Loaded(
        val file: SourceFile,
        val loaders: List<SourceFile>
    )

    /** The stub scripts among [paths], or among the files of the repository when [paths] is null. */
    fun stubs(paths: List<String>?): List<SourceFile> =
        (paths ?: context.repositoryFiles)
            .filter { testFiles.mayBeSupport(it) && !context.link(it) }
            .mapNotNull { path ->
                context.read(path)?.takeIf { !Scanner.generated(it) }?.let { text ->
                    testFiles.supportOf(path, text)?.let { SourceFile(path, it, text) }
                }
            }

    /** The files that [tests] load, and the files among [paths] that a test of the repository loads. */
    fun loaded(
        paths: List<String>?,
        tests: List<SourceFile>
    ): List<Loaded> {
        val listed = tests.map { it.path }.toSet()
        val named = paths.orEmpty().filter { it !in listed && !testFiles.isTest(it) && !testFiles.isProduction(it) }
        val candidates =
            tests.flatMap { test ->
                context.functions
                    .files(test)
                    .drop(1)
                    .map { it.path to it.language }
            } +
                named.mapNotNull { path -> Languages.of(context.root, path)?.let { path to it } }
        return candidates
            .distinctBy { it.first }
            .filter { (path, _) -> !context.link(path) }
            .mapNotNull { (path, language) ->
                val loaders = context.functions.loaders(path, language)
                val text = context.read(path)?.takeIf { loaders.isNotEmpty() && !Scanner.generated(it) }
                text?.let { Loaded(SourceFile(path, language, it), loaders) }
            }
    }
}
