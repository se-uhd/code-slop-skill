package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.Functions
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.hasGeneratedHeader

/**
 * The test functions that a test file can call: the functions that it declares and those in the files that it loads
 * ([LanguageAdapter.loads]), directly or through another loaded file. A call of such a function checks what its body
 * checks. Production files and the vendored copies that [leftOut] marks (GLOSSARY.md) do not hold test functions, so
 * a library that a test loads to test it adds none. [paths] lists the files relative to the root, and [load] gives the
 * source file of one. Both see the same version of the repository as the test file, such as the base of a change.
 */
class TestFunctions(
    private val testFiles: TestFiles,
    paths: () -> List<String>,
    private val load: (String, LanguageAdapter) -> SourceFile?,
    private val leftOut: (String) -> Boolean
) {
    private val paths by lazy(paths)
    private val sources = mutableMapOf<String, SourceFile?>()
    private val loaders = mutableMapOf<String, Map<String, List<SourceFile>>>()

    /**
     * The files that [file] loads when a test in [testDirectory] runs, with an extension of its language. None of them
     * is a production, generated, or test file, a stub script on the path of a test, or a file that [leftOut] marks.
     */
    fun loaded(
        file: SourceFile,
        testDirectory: String
    ): List<String> {
        val patterns = file.language.loads(file, testDirectory)
        return paths.filter { path ->
            path.substringAfterLast('.') in file.language.extensions && patterns.any { it.matches(path) } &&
                !testFiles.isProduction(path) && !testFiles.isGenerated(path) && !testFiles.isTest(path) &&
                !testFiles.mayBeSupport(path) && !leftOut(path)
        }
    }

    /**
     * The test files among [paths] that load the [language] file at [path], directly or through another loaded file,
     * such as each bats test with `load helper` for `tests/helper.bash`. It reads the tests of a language once.
     */
    fun loaders(
        path: String,
        language: LanguageAdapter
    ): List<SourceFile> =
        loaders
            .getOrPut(language.id) {
                paths
                    .filter { testFiles.languageOf(it) == language }
                    .mapNotNull { test -> load(test, language) }
                    .flatMap { test -> files(test, LoadPaths.directory(test.path)).drop(1).map { it.path to test } }
                    .groupBy({ it.first }, { it.second })
            }[path]
            .orEmpty()

    /**
     * The distinct directories of the tests that load [file]: the directory of [file] itself when it is a test or no
     * test loads it, else those of its loaders.
     */
    fun testDirectories(file: SourceFile): List<String> {
        val tests =
            if (testFiles.isTest(file.path)) {
                listOf(file.path)
            } else {
                loaders(file.path, file.language).map { it.path }.ifEmpty { listOf(file.path) }
            }
        return tests.map(LoadPaths::directory).distinct()
    }

    private fun reached(file: SourceFile): List<SourceFile> =
        testDirectories(file).flatMap { files(file, it) }.distinctBy { it.path }

    /** [file] and the files that it loads, also through other loaded files, when a test in [testDirectory] runs. */
    fun files(
        file: SourceFile,
        testDirectory: String
    ): List<SourceFile> {
        val found = linkedMapOf(file.path to file)
        val queue = ArrayDeque(listOf(file))
        while (queue.isNotEmpty()) {
            for (path in loaded(queue.removeFirst(), testDirectory).filter { it !in found }) {
                source(path, file.language)?.let {
                    found[path] = it
                    queue += it
                }
            }
        }
        return found.values.toList()
    }

    /**
     * The names of the functions that [file] can call and that check a result: [checks] holds for the function in the
     * file that declares it, or its body calls another function that checks a result.
     */
    fun checking(
        file: SourceFile,
        checks: (SourceFile, DeclaredFunction) -> Boolean
    ): Set<String> {
        val graph = Graph(reached(file))
        val result = graph.declared.filter { (source, function) -> checks(source, function) }.map { it.second.name }
        val checking = result.toMutableSet()
        var added = checking.toSet()
        while (added.isNotEmpty()) {
            val callees = added
            added =
                graph.declared
                    .filter { (source, function) -> graph.callsIn(source, function.body).any { it.first in callees } }
                    .map { it.second.name }
                    .toSet() - checking
            checking += added
        }
        return checking
    }

    /**
     * The number of checks in [file], each an offset from [checks], where a call of a test function counts the checks
     * in its body. A call that is a check itself counts at least once. The body of a function that its own file calls
     * counts only through those calls, and a call in a cycle, including a recursive call, counts zero.
     */
    fun count(
        file: SourceFile,
        checks: (SourceFile) -> List<Int>
    ): Int = Counter(Graph(reached(file)), checks).value(file, 0..file.code.length, emptySet())

    private class Counter(
        private val graph: Graph,
        private val checks: (SourceFile) -> List<Int>
    ) {
        private val offsets = mutableMapOf<String, Set<Int>>()
        private val weights = mutableMapOf<String, Int>()

        fun value(
            source: SourceFile,
            range: IntRange,
            stack: Set<String>
        ): Int {
            val inner = graph.called(source).filter { it.body != range && it.body.first in range }.map { it.body }
            val checked = offsets.getOrPut(source.path) { checks(source).toSet() }

            fun counted(offset: Int): Boolean = offset in range && inner.none { offset in it }
            val calls = graph.callsIn(source, range).filter { counted(it.second) }
            val called = calls.map { it.second }.toSet()
            return checked.filter { counted(it) && it !in called }.size +
                calls.sumOf { (name, offset) ->
                    weight(name, stack).let { if (offset in checked) maxOf(it, 1) else it }
                }
        }

        private fun weight(
            name: String,
            stack: Set<String>
        ): Int =
            if (name in stack) {
                0
            } else {
                weights.getOrPut(name) {
                    val (source, function) = graph.declaration(name) ?: return@getOrPut 0
                    value(source, function.body, stack + name)
                }
            }
    }

    private class Graph(
        files: List<SourceFile>
    ) {
        val declared: List<Pair<SourceFile, DeclaredFunction>> =
            files.flatMap { source -> source.functions.map { source to it } }
        private val names = declared.map { it.second.name }.toSet()
        private val calls =
            files.associate { source ->
                source.path to
                    Functions.calls(source, names).filter { (name, offset) ->
                        source.functions.none { it.name == name && offset in it.body }
                    }
            }

        fun declaration(name: String): Pair<SourceFile, DeclaredFunction>? =
            declared.firstOrNull { it.second.name == name }

        fun callsIn(
            source: SourceFile,
            range: IntRange
        ): List<Pair<String, Int>> = calls.getValue(source.path).filter { it.second in range }

        fun called(source: SourceFile): List<DeclaredFunction> {
            val names = calls.getValue(source.path).map { it.first }.toSet()
            return source.functions.filter { it.name in names }
        }
    }

    private fun source(
        path: String,
        language: LanguageAdapter
    ): SourceFile? =
        sources.getOrPut(path) {
            load(path, language)?.takeIf { !hasGeneratedHeader(it.text) }
        }
}
