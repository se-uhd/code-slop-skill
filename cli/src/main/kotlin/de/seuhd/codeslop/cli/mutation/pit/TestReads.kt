package de.seuhd.codeslop.cli.mutation.pit

import java.nio.file.Files
import java.nio.file.Path

/**
 * The record of the reads: the files of the checkout that each test class read in the task `testReads`, by their paths
 * from the root of the repository (ADR 020). The record also names the top-level main classes that each test class
 * loaded. A test class that started a process has the path [PROCESS], since the process can read any file. Each line
 * holds a test class, [READ] or [LOAD], and a path or a class, separated by tabs.
 */
class TestReads(
    reads: Collection<Pair<String, String>>,
    loads: Collection<Pair<String, String>> = emptyList()
) {
    private val readers: Map<String, Set<String>> =
        reads
            .filter { (_, path) -> path != PROCESS }
            .groupBy({ it.second }, { it.first })
            .mapValues { (_, classes) -> classes.toSet() }

    private val loaders: Map<String, Set<String>> =
        loads.groupBy({ it.second }, { it.first }).mapValues { (_, tests) -> tests.toSet() }

    /** The test classes that started a process. */
    val processes: Set<String> = reads.filter { (_, path) -> path == PROCESS }.map { it.first }.toSet()

    /** The top-level main classes that a test class loaded. */
    val loaded: Set<String> = loaders.keys

    /** The lines of the record in the order of the test classes, the kinds, and the values. */
    val lines: List<String> =
        (reads.map { (test, path) -> "$test\t$READ\t$path" } + loads.map { (test, type) -> "$test\t$LOAD\t$type" })
            .distinct()
            .sorted()

    /** The test classes that read the file [path]. */
    fun readers(path: String): Set<String> = readers[path].orEmpty()

    /** The test classes that loaded one of the top-level main classes [classes]. */
    fun loaders(classes: Collection<String>): Set<String> = classes.flatMap { loaders[it].orEmpty() }.toSet()

    /**
     * The test classes that read a file in the folder of [path] or below it. Without such a class, those of the parent
     * folder, and so on up to the root, where they are the classes that read any file.
     */
    fun nearest(path: String): Set<String> {
        var folder = path.substringBeforeLast('/', "")
        while (true) {
            val prefix = if (folder.isEmpty()) "" else "$folder/"
            val found =
                readers
                    .filterKeys { it.startsWith(prefix) }
                    .values
                    .flatten()
                    .toSet()
            if (found.isNotEmpty() || folder.isEmpty()) return found
            folder = folder.substringBeforeLast('/', "")
        }
    }

    companion object {
        /** The path of the line of a test class that started a process. */
        const val PROCESS = "*"

        /** The kind of a line with a file that a test class read. */
        const val READ = "read"

        /** The kind of a line with a top-level main class that a test class loaded. */
        const val LOAD = "load"

        private const val FIELDS = 3

        /** The record in the file [file], of which a line without three fields adds nothing. */
        fun read(file: Path): TestReads {
            val fields = Files.readAllLines(file).map { it.split('\t', limit = FIELDS) }.filter { it.size == FIELDS }
            return TestReads(of(fields, READ), of(fields, LOAD))
        }

        private fun of(
            fields: List<List<String>>,
            kind: String
        ): List<Pair<String, String>> = fields.filter { it[1] == kind }.map { it[0] to it[2] }
    }
}
