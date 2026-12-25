package de.seuhd.codeslop.pitestchangedlinesplugin

import java.nio.file.Files
import java.nio.file.Path

/**
 * The changed lines of source files. A file is named by the path of its package and its file name, such as `a/b/C.kt`
 * for the file `C.kt` with `package a.b`. Each line of the text holds one file and its ranges of lines, such as
 * `a/b/C.kt 3-5,9`, and a file may appear on several lines.
 */
class LineRanges private constructor(
    private val ranges: Map<String, List<IntRange>>
) {
    /** The files that have a range. */
    val files: Set<String> get() = ranges.keys

    /** Whether [line] of [file] is in one of the ranges of the file. */
    fun contains(
        file: String,
        line: Int
    ): Boolean = ranges[file].orEmpty().any { line in it }

    companion object {
        private val ENTRY = Regex("""(\S+)\s+(\d+(?:-\d+)?(?:,\d+(?:-\d+)?)*)""")

        /** Reads the ranges from [path]. Fails on a line that does not name a file and its ranges. */
        fun read(path: Path): LineRanges = parse(Files.readAllLines(path))

        /** Parses [lines] and skips blank lines. Fails on a line that does not name a file and its ranges. */
        fun parse(lines: List<String>): LineRanges =
            LineRanges(
                lines
                    .filter { it.isNotBlank() }
                    .map { entry(it.trim()) }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { [_, ranges] -> ranges.flatten() }
            )

        private fun entry(text: String): Pair<String, List<IntRange>> {
            val match =
                requireNotNull(ENTRY.matchEntire(text)) {
                    "A line of the line ranges must have the form <package path>/<file> <first>-<last>,..., not $text"
                }
            return match.groupValues[1] to match.groupValues[2].split(',').map { range(it, text) }
        }

        private fun range(
            range: String,
            line: String
        ): IntRange {
            val first = range.substringBefore('-').toInt()
            val last = range.substringAfter('-', range).toInt()
            require(first in 1..last) {
                "The range $range of the line ranges must start at line 1 or later and end at its start or later: $line"
            }
            return first..last
        }
    }
}
