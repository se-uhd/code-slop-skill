package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.Functions
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The functions of the tests that a test file can call: the functions that it declares, and those of the files that it
 * loads ([LanguageAdapter.loads]), also through another loaded file. A call of such a function checks what its body
 * checks. A production file holds no function of the tests, so a library that a test loads to test it adds none, and
 * neither does a generated file. [paths] lists the files of the repository relative to the root, and [read] reads one,
 * both in the state of the test file, such as the working tree or the base of a change.
 */
class TestFunctions(
    private val testFiles: TestFiles,
    paths: () -> List<String>,
    private val read: (String) -> String?,
    private val languages: List<LanguageAdapter> = Languages.all
) {
    private val paths by lazy(paths)
    private val sources = mutableMapOf<String, SourceFile?>()
    private val loaders = mutableMapOf<String, Map<String, List<SourceFile>>>()

    /**
     * The paths of the files of the tests that [file] loads: no production file, no test, no stub script that a test
     * puts on its path ([TestFiles.mayBeSupport]), and not [file] itself.
     */
    fun loaded(file: SourceFile): List<String> {
        val patterns = file.language.loads(file)
        return if (patterns.isEmpty()) {
            emptyList()
        } else {
            paths.filter { path ->
                path != file.path && patterns.any { it.matches(path) } && !testFiles.isProduction(path) &&
                    !testFiles.isTest(path) && !testFiles.mayBeSupport(path)
            }
        }
    }

    /**
     * The test files among [paths] that load the file at [path] of [language], also through another loaded file, such
     * as each test of bats with `load helper` for `tests/helper.bash`. The tests of a language are read once.
     */
    fun loaders(
        path: String,
        language: LanguageAdapter
    ): List<SourceFile> =
        loaders
            .getOrPut(language.id) {
                paths
                    .filter { testFiles.languageOf(it) == language }
                    .mapNotNull { test -> read(test)?.let { SourceFile(test, language, it) } }
                    .flatMap { test -> files(test).drop(1).map { it.path to test } }
                    .groupBy({ it.first }, { it.second })
            }[path]
            .orEmpty()

    /** [file] and the files of the tests of its language that it loads, also through another loaded file. */
    fun files(file: SourceFile): List<SourceFile> {
        val found = linkedMapOf(file.path to file)
        val queue = ArrayDeque(listOf(file))
        while (queue.isNotEmpty()) {
            for (path in loaded(queue.removeFirst()).filter { it !in found }) {
                source(path)?.takeIf { it.language.id == file.language.id }?.let {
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
        val graph = Graph(files(file))
        val result = graph.declared.filter { (source, function) -> checks(source, function) }.map { it.second.name }
        val checking = result.toMutableSet()
        var added = checking.toSet()
        while (added.isNotEmpty()) {
            val callees = added
            added =
                graph.declared
                    .filter { (source, function) ->
                        function.name !in checking && graph.callsIn(source, function.body).any { it.first in callees }
                    }.map { it.second.name }
                    .toSet()
            checking += added
        }
        return checking
    }

    /**
     * The checks of [file], each an offset of [checks], with each call of a function of the tests in place of the
     * checks of its body. A call that is a check itself counts at least once. The body of a function that its file
     * calls counts only through its calls, and a call in a cycle, also in the body of its function, counts nothing.
     */
    fun count(
        file: SourceFile,
        checks: (SourceFile) -> List<Int>
    ): Int = Counter(Graph(files(file)), checks).value(file, 0..file.code.length, emptySet())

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
            return checked.count { counted(it) && it !in called } +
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

    private fun source(path: String): SourceFile? =
        sources.getOrPut(path) {
            read(path)?.takeIf { !Scanner.generated(it) }?.let { text ->
                Languages.of(path, languages) { text }?.let { SourceFile(path, it, text) }
            }
        }
}
