package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * The committed count of the errors of each rule in each file that a repository tolerates. A count may only fall: a
 * new error fails the scan, and an old one is tolerated until someone removes it.
 */
class Baseline(
    val counts: Map<Key, Int>
) {
    data class Key(
        val rule: String,
        val path: String
    )

    /** An entry that allows [count] errors where the baseline that it is compared with allows only [allowed]. */
    data class Raise(
        val key: Key,
        val count: Int,
        val allowed: Int
    )

    fun allowed(key: Key): Int = counts[key] ?: 0

    /**
     * The entries that allow more than [base], after the files that [renames] moved get their new paths in both, by
     * path and rule. `scan-tests --check-baseline-against` and the hooks compare a baseline this way (ADR 012).
     */
    fun raisesOver(
        base: Baseline,
        renames: Map<String, String>
    ): List<Raise> {
        val old = base.renamed(renames)
        return renamed(renames)
            .counts
            .filter { (key, count) -> count > old.allowed(key) }
            .map { (key, count) -> Raise(key, count, old.allowed(key)) }
            .sortedWith(compareBy({ it.key.path }, { it.key.rule }))
    }

    /** The baseline with the paths that [renames] moved replaced by their new paths, with the counts added up. */
    fun renamed(renames: Map<String, String>): Baseline =
        Baseline(
            counts.entries
                .groupBy({ Key(it.key.rule, renames[it.key.path] ?: it.key.path) }, { it.value })
                .mapValues { it.value.sum() }
        )

    fun write(file: Path) {
        val lines =
            counts.entries
                .filter { it.value > 0 }
                .sortedWith(compareBy({ it.key.path }, { it.key.rule }))
                .map { "${it.key.rule}\t${it.key.path}\t${it.value}" }
        RepositoryPaths.write(file, (listOf(HEADER) + lines).joinToString("\n", postfix = "\n"))
    }

    companion object {
        const val DEFAULT_PATH = "code-slop-baseline.tsv"
        private const val HEADER =
            "# The errors of code-slop scan-tests that this repository tolerates: rule, file, and count. A count may " +
                "only fall (scan-tests --update-baseline)."
        private const val FIELDS = 3

        fun parse(text: String): Baseline =
            Baseline(
                text
                    .lines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
                    .filter { it.size == FIELDS && it[2].toIntOrNull() != null }
                    .associate { Key(it[0], it[1]) to it[2].toInt() }
            )

        /** Whether [file] starts with the header of a baseline, so that a command may replace it. */
        fun isBaseline(file: Path): Boolean =
            Files.isRegularFile(file) && Files.newBufferedReader(file).use { it.readLine() } == HEADER

        fun read(file: Path): Baseline =
            if (Files.isRegularFile(file)) parse(Files.readString(file)) else Baseline(emptyMap())
    }
}
