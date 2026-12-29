package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The support files in the repository: each stub script that [TestFiles.supportOf] accepts, and each file that a test
 * loads ([TestFunctions.loaded]) and that no glob of `[tests] exclude` matches. A loaded file is a module that a
 * TypeScript test imports by a relative path, such as `test/fake-tmux.ts`, or the file of `load helper` in bats. It is
 * in the language of the test and is not a test, production code, a generated file, or a vendored copy.
 */
class SupportFiles(
    private val testFiles: TestFiles,
    private val context: ScanContext
) {
    /** A file that tests load, with its [loaders], the test files that load it. */
    data class Loaded(
        val file: SourceFile,
        val loaders: List<SourceFile>
    )

    /** The stub scripts among [paths], or among all repository files when [paths] is null. */
    fun stubs(paths: List<String>?): List<SourceFile> =
        (paths ?: context.repositoryFiles)
            .filter { testFiles.mayBeSupport(it) && !context.link(it) }
            .mapNotNull { path ->
                context.read(path)?.let { text ->
                    testFiles.supportOf(path, text)?.let { SourceFile(path, it, text) }
                }
            }

    /** The files that [tests] load, also through another file, and that the scan skips for a link on their path. */
    fun links(tests: List<SourceFile>): List<String> =
        tests
            .flatMap { test ->
                val directory = LoadPaths.directory(test.path)
                context.functions.files(test, directory).flatMap { context.functions.loaded(it, directory) }
            }.distinct()
            .filter(context::link)

    /** The files that [tests] load, and the files among [paths] that any test in the repository loads. */
    fun loaded(
        paths: List<String>?,
        tests: List<SourceFile>
    ): List<Loaded> {
        val listed = tests.map { it.path }.toSet()
        val named = paths.orEmpty().filter { it !in listed && !testFiles.isTest(it) && !testFiles.isProduction(it) }
        val candidates =
            tests.flatMap { test ->
                context.functions
                    .files(test, LoadPaths.directory(test.path))
                    .drop(1)
                    .map { it.path to it.language }
            } +
                named.mapNotNull { path -> Languages.of(context.root, path)?.let { path to it } }
        return candidates
            .distinctBy { it.first }
            .filter { [path, _] -> !context.link(path) && !testFiles.isExcluded(path) }
            .mapNotNull { [path, language] ->
                val loaders = context.functions.loaders(path, language)
                val file = if (loaders.isEmpty()) null else context.sources.of(path, language)
                file?.let { Loaded(it, loaders) }
            }
    }
}
