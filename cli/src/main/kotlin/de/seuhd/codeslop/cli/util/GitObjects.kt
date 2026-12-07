package de.seuhd.codeslop.cli.util

import java.nio.file.Path

/** The object IDs of many names or files of a repository, with one Git process for all of them. */
object GitObjects {
    private val OBJECT = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    /**
     * The object that each of [names] names in the repository of [dir], such as `HEAD^{tree}` or `<commit>:<path>`,
     * as `git rev-parse --verify` gives it, or null for a missing one. A name with a line break counts as missing.
     */
    fun named(
        dir: Path,
        names: Collection<String>
    ): Map<String, String?> {
        val asked = names.filter { '\n' !in it }.distinct()
        val output =
            asked.takeIf { it.isNotEmpty() }?.let {
                Git.exec(dir, listOf("cat-file", "--batch-check=%(objectname)"), it.joinToString("\n", postfix = "\n"))
            }
        val lines =
            output
                ?.takeIf { it.code == 0 }
                ?.text
                ?.lines()
                .orEmpty()
        val found = asked.zip(lines).toMap().filterValues { OBJECT.matches(it) }
        return names.associateWith { found[it] }
    }

    /**
     * The object ID of the content of each of [files], as `git hash-object` gives it, or null for each when Git fails.
     */
    fun hashes(
        dir: Path,
        files: List<Path>
    ): Map<Path, String?> {
        if (files.isEmpty()) return emptyMap()
        val lines = Git.run(dir, "hash-object", "--", *files.map { it.toString() }.toTypedArray())?.lines()
        return if (lines?.size == files.size) files.zip(lines).toMap() else files.associateWith { null }
    }
}
