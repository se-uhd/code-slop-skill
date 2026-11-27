package de.seuhd.codeslop.cli.tests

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

    fun allowed(key: Key): Int = counts[key] ?: 0

    fun write(file: Path) {
        Files.createDirectories(file.toAbsolutePath().parent)
        val lines =
            counts.entries
                .filter { it.value > 0 }
                .sortedWith(compareBy({ it.key.path }, { it.key.rule }))
                .map { "${it.key.rule}\t${it.key.path}\t${it.value}" }
        Files.writeString(file, (listOf(HEADER) + lines).joinToString("\n", postfix = "\n"))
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

        fun read(file: Path): Baseline =
            if (Files.isRegularFile(file)) parse(Files.readString(file)) else Baseline(emptyMap())
    }
}
