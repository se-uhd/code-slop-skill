package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The support files of the tests in the repository at [root]: each stub script that [TestFiles.supportOf] takes, and
 * each file that a scanned test imports by a relative path, such as a fake in `test/fake-tmux.ts`. An imported support
 * file has the language of the test and is neither a test nor production code. A generated file is no support file.
 */
class SupportFiles(
    private val root: Path,
    private val testFiles: TestFiles,
    private val context: ScanContext
) {
    /** The support files among [paths], or among the files of the repository when [paths] is null, and of [tests]. */
    fun of(
        paths: List<String>?,
        tests: List<SourceFile>
    ): List<SourceFile> {
        val stubs = (paths ?: context.repositoryFiles).filter { testFiles.mayBeSupport(it) && !context.link(it) }
        return (stubs.map { it to null } + imported(tests)).mapNotNull { (path, language) ->
            context.read(path)?.takeIf { !Scanner.generated(it) }?.let { text ->
                (language ?: testFiles.supportOf(path, text))?.let { SourceFile(path, it, text) }
            }
        }
    }

    private fun imported(tests: List<SourceFile>): List<Pair<String, LanguageAdapter?>> {
        val listed = tests.map { it.path }.toSet()
        return tests
            .flatMap { test ->
                test.imports.relative
                    .mapNotNull { module(test.path, it) }
                    .map { it to test.language }
            }.filter { (path, language) ->
                path !in listed && !testFiles.isTest(path) && !testFiles.isProduction(path) && !context.link(path) &&
                    path.substringAfterLast('.') in language.extensions
            }.distinctBy { it.first }
    }

    private fun module(
        from: String,
        module: String
    ): String? {
        val path =
            Path
                .of(from)
                .resolveSibling(module)
                .normalize()
                .invariantSeparatorsPathString
        val stem = path.substringBeforeLast('.')
        return listOf(path, "$stem.ts", "$path.ts", "$path/index.ts").firstOrNull {
            !it.startsWith("../") && context.exists(it) && !Files.isDirectory(root.resolve(it))
        }
    }
}
