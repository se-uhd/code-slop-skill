package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Csv
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path

/**
 * The committed error counts per rule and file that a repository tolerates. A count may only go down: A new error
 * fails the scan, and an old one stays tolerated until someone removes it. The file is CSV with the header
 * `rule,file,count` (ADR 005).
 */
class Baseline(
    val counts: Map<Key, Int>,
    /** The numbers of the lines that are not valid entries, such as a first line that is not the header. */
    val malformed: List<Int> = emptyList(),
    private val header: Boolean = true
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
     * The entries that allow more than [base], sorted by path and rule, after both baselines take the new paths of
     * [renames]. `check-baseline` and the hooks compare baselines this way (ADR 008).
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

    /** The baseline with the old paths of [renames] replaced by the new ones, adding up counts that share a key. */
    fun renamed(renames: Map<String, String>): Baseline =
        Baseline(
            counts.entries
                .groupBy({ Key(it.key.rule, renames[it.key.path] ?: it.key.path) }, { it.value })
                .mapValues { it.value.sum() },
            malformed,
            header
        )

    /** A row of a failure for each line of [malformed], at [path] and the line number. */
    fun problems(path: String): List<String> =
        malformed.mapIndexed { index, line ->
            if (index == 0 && !header) {
                row(MALFORMED, "The line is not the header $HEADER_LINE of a baseline.", path, line)
            } else {
                row(MALFORMED, "$NO_ENTRY separated by commas.", path, line)
            }
        }

    fun write(file: Path) {
        val entries =
            counts.entries
                .filter { it.value > 0 }
                .sortedWith(compareBy({ it.key.path }, { it.key.rule }))
                .map { listOf(it.key.rule, it.key.path, it.value.toString()) }
        RepositoryPaths.write(file, Csv.format(listOf(HEADER) + entries))
    }

    companion object {
        const val DEFAULT_PATH = "code-slop-baseline.csv"
        private val HEADER = listOf("rule", "file", "count")
        private val HEADER_LINE = HEADER.joinToString(",")
        private const val NO_ENTRY = "The line is not a baseline entry: a rule, a file, and a count,"

        // ADR-005 a row of the baseline holds the columns of its header: the rule, the file, and the count
        private const val FIELDS = 3
        private const val MALFORMED = "malformed-baseline"

        /** The baseline path that `[tests] baseline` sets in [config], or [DEFAULT_PATH]. */
        fun path(config: Config): String = config.string("tests.baseline") ?: DEFAULT_PATH

        /** The entries of the CSV [text], where a count may end with whitespace, and the numbers of its bad lines. */
        fun parse(text: String): Baseline {
            val records = Csv.parse(text)
            val header = records.firstOrNull()?.let { it.fields == HEADER } ?: true
            val malformed = if (header) mutableListOf() else mutableListOf(records.first().line)
            val counts = mutableMapOf<Key, Int>()
            for (record in records.drop(1)) {
                val entry = entry(record.fields)
                if (entry != null) counts += entry else malformed += record.line
            }
            return Baseline(counts, malformed, header)
        }

        private fun entry(fields: List<String>?): Pair<Key, Int>? {
            val valid = fields?.takeIf { it.size == FIELDS && it.none(String::isBlank) }
            val count =
                valid
                    ?.get(2)
                    ?.trim()
                    ?.toIntOrNull()
                    ?.takeIf { it >= 0 }
            return if (valid != null && count != null) Key(valid[0], valid[1]) to count else null
        }

        /** Whether [file] starts with the baseline header, so that a command may overwrite it. */
        fun isBaseline(file: Path): Boolean =
            Files.isRegularFile(file) && Files.newBufferedReader(file).use { it.readLine() } == HEADER_LINE

        fun read(file: Path): Baseline =
            if (Files.isRegularFile(file)) parse(Files.readString(file)) else Baseline(emptyMap())
    }
}
