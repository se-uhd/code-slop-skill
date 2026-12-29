package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.Functions
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.pair

/**
 * The test functions that a test file can call: the functions that it declares and those in the files that it loads
 * ([LanguageAdapter.loads]), directly or through another loaded file. A call of such a function checks what its body
 * checks. Production files and the vendored copies that [leftOut] marks (GLOSSARY.md) do not hold test functions, so
 * a library that a test loads to test it adds none. [paths] lists the files relative to the root, and [load] gives the
 * source file of one. Both read the same version of the repository as the test file, such as the base of a change.
 * [count] takes a call for the function of the innermost block around it, else of an outer block, else a top-level one.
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
    private val loads = mutableMapOf<Pair<String, String>, List<String>>()

    /**
     * The files that [file] loads when a test in [testDirectory] runs, with an extension of its language. None of them
     * is a production, generated, or test file, a stub script on the path of a test, or a file that [leftOut] marks.
     */
    fun loaded(
        file: SourceFile,
        testDirectory: String
    ): List<String> =
        loads.getOrPut(file.path to testDirectory) {
            val patterns = file.language.loads(file, testDirectory)
            paths.filter { path ->
                path.substringAfterLast('.') in file.language.extensions && patterns.any { it.matches(path) } &&
                    !testFiles.isProduction(path) && !testFiles.isGenerated(file.language, path) &&
                    !testFiles.isTest(path) && !testFiles.mayBeSupport(path) && !leftOut(path)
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
     * file that declares it, or its body calls another function that checks a result. A call matches every function
     * of its name, as a function that a shell test declares also runs for the helpers that the test calls.
     */
    fun checking(
        file: SourceFile,
        checks: (SourceFile, DeclaredFunction) -> Boolean
    ): Set<String> {
        val graph = Graph(reached(file))
        val checking =
            graph.declared
                .filter { checks(it.source, it.function) }
                .map { it.function.name }
                .toMutableSet()
        var added = checking.toSet()
        while (added.isNotEmpty()) {
            val callees = added
            added =
                graph.declared
                    .filter { declared -> graph.names(declared.source, declared.function.body).any { it in callees } }
                    .map { it.function.name }
                    .toSet() - checking
            checking += added
        }
        return checking
    }

    /**
     * The number of checks in [file] at the offsets of [checks]. A call counts as the checks in the body that it calls,
     * at least once when it is a check and zero in a cycle. A body that its own file calls counts only at those calls.
     * A shell function that a test declares also runs for the calls in a helper, which count without it, as a minimum.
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
        private val weights = mutableMapOf<Declaration, Int>()

        fun value(
            source: SourceFile,
            range: IntRange,
            stack: Set<Declaration>
        ): Int {
            val inner = graph.called(source).filter { it.body != range && it.body.first in range }.map { it.body }
            val checked = offsets.getOrPut(source.path) { checks(source).toSet() }

            fun counted(offset: Int): Boolean = offset in range && inner.none { offset in it }
            val calls = graph.callsIn(source, range).filter { counted(it.offset) }
            val called = calls.map { it.offset }.toSet()
            return checked.filter { counted(it) && it !in called }.size +
                calls.sumOf { call ->
                    weight(call.target, stack).let { if (call.offset in checked) maxOf(it, 1) else it }
                }
        }

        private fun weight(
            target: Declaration,
            stack: Set<Declaration>
        ): Int =
            if (target in stack) {
                0
            } else {
                weights.getOrPut(target) { value(target.source, target.function.body, stack + target) }
            }
    }

    private class Declaration(
        val source: SourceFile,
        val function: DeclaredFunction,
        val block: IntRange?
    )

    private class Call(
        val offset: Int,
        val target: Declaration
    )

    private class Graph(
        files: List<SourceFile>
    ) {
        val declared: List<Declaration> = files.flatMap(::declarations)
        private val named = declared.groupBy { it.function.name }
        private val calls = files.associate { source -> source.path to Functions.calls(source, named.keys) }
        private val resolved by lazy {
            files.associate { source ->
                source.path to
                    calls.getValue(source.path).mapNotNull { [name, offset] ->
                        resolve(source, name, offset)
                            ?.takeIf { it.source.path != source.path || offset !in it.function.body }
                            ?.let { Call(offset, it) }
                    }
            }
        }

        fun names(
            source: SourceFile,
            range: IntRange
        ): List<String> = calls.getValue(source.path).filter { it.second in range }.map { it.first }

        fun callsIn(
            source: SourceFile,
            range: IntRange
        ): List<Call> = resolved.getValue(source.path).filter { it.offset in range }

        fun called(source: SourceFile): List<DeclaredFunction> =
            resolved
                .getValue(source.path)
                .map { it.target }
                .filter { it.source.path == source.path }
                .map { it.function }

        private fun resolve(
            source: SourceFile,
            name: String,
            offset: Int
        ): Declaration? {
            val candidates = named.getValue(name)
            val local =
                candidates
                    .filter { it.source.path == source.path }
                    .mapNotNull { candidate -> candidate.block?.takeIf { offset in it }?.let { candidate to it.first } }
                    .maxByOrNull { it.second }
                    ?.first
            return local ?: candidates.firstOrNull { it.block == null }
        }

        private fun declarations(source: SourceFile): List<Declaration> {
            val statements by lazy { TestRanges(source).ranges }
            return source.functions.map { function ->
                val tokens = source.tokens
                val block =
                    tokens.enclosings(tokens.indexAt(function.offset)).firstNotNullOfOrNull { open ->
                        tokens.pair(open)?.takeIf { statements.any { open in it } }
                    }
                Declaration(source, function, block?.let { tokens[it.first].start until tokens[it.last].end })
            }
        }
    }

    private fun source(
        path: String,
        language: LanguageAdapter
    ): SourceFile? =
        sources.getOrPut(path) {
            load(path, language)
        }
}
