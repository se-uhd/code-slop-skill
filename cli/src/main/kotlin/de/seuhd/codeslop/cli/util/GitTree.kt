package de.seuhd.codeslop.cli.util

import java.nio.file.Path

/**
 * The files at [revision] in the repository at [root]. It reads each file by the object ID that `git ls-tree -z` gives
 * for its path, so that no path passes through input that is split at line feeds. It lists the tree without sizes, so
 * that a partial clone fetches only the blobs that a caller reads.
 */
class GitTree(
    private val root: Path,
    private val revision: String
) {
    private class Entry(
        val mode: String,
        val id: String
    )

    private val entries: Map<String, Entry> by lazy {
        val listing = checkNotNull(Git.exec(root, listOf("ls-tree", "-r", "-z", revision))) { "cannot list $revision" }
        String(listing.takeIf { it.code == 0 }?.bytes ?: ByteArray(0), Charsets.UTF_8)
            .split('\u0000')
            .filter { '\t' in it }
            .associate { record ->
                val fields = record.substringBefore('\t').split(' ').filter { it.isNotEmpty() }
                record.substringAfter('\t') to Entry(fields[0], fields[2])
            }
    }

    /** The paths of the files in the tree, including symbolic links. */
    val paths: List<String> get() = entries.keys.toList()

    /**
     * The bytes of the regular file at [path], or null when it is absent or a symbolic link. With [strict], a blob that
     * Git does not return throws.
     */
    fun bytes(
        path: String,
        strict: Boolean = false
    ): ByteArray? {
        val entry = entries[path]?.takeIf { it.mode in REGULAR } ?: return null
        val bytes = blob(entry.id)
        check(bytes != null || !strict) { "Git does not return its blob at $revision" }
        return bytes
    }

    private fun blob(id: String): ByteArray? =
        Git.exec(root, listOf("cat-file", "blob", id))?.takeIf { it.code == 0 }?.bytes

    private companion object {
        private val REGULAR = setOf("100644", "100755")
    }
}
