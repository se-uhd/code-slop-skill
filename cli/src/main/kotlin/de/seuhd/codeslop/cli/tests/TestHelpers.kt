package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The helpers of the tests in the repository at [root]. A helper is a file that a test imports by a relative path, such
 * as a fake in `test/fake-tmux.ts`. It has the language of the test and is neither a test nor production code.
 */
class TestHelpers(
    private val root: Path,
    private val testFiles: TestFiles,
    private val context: ScanContext
) {
    /** The helpers that [tests] import, each with its language. */
    fun of(tests: List<SourceFile>): Map<String, LanguageAdapter> {
        val listed = tests.map { it.path }.toSet()
        return tests
            .flatMap { test ->
                test.imports.relative
                    .mapNotNull { module(test.path, it) }
                    .map { it to test.language }
            }.filter { (path, language) ->
                path !in listed && !testFiles.isTest(path) && !testFiles.isProduction(path) && !context.link(path) &&
                    path.substringAfterLast('.') in language.extensions
            }.toMap()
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
