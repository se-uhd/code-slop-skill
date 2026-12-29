package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path

/**
 * The files at [revision] in the repository at [root]. It reads each file by the object ID that `git ls-tree -z` gives
 * for its path, so that no path passes through input that is split at line feeds. It lists the tree without sizes, so
 * that a partial clone fetches only the blobs that a caller reads. The [replaced] files, object IDs by path, take the
 * place of those at the revision, and null removes a file.
 */
class GitTree(
    private val root: Path,
    private val revision: String,
    private val replaced: Map<String, String?> = emptyMap()
) {
    private class Entry(
        val mode: String,
        val id: String
    )

    private val entries: Map<String, Entry> by lazy {
        val listing = checkNotNull(Git.exec(root, listOf("ls-tree", "-r", "-z", revision))) { "cannot list $revision" }
        val listed =
            String(listing.takeIf { it.code == 0 }?.bytes ?: ByteArray(0), Charsets.UTF_8)
                .split('\u0000')
                .filter { '\t' in it }
                .associate { record ->
                    val fields = record.substringBefore('\t').split(' ').filter { it.isNotEmpty() }
                    record.substringAfter('\t') to Entry(fields[0], fields[2])
                }
        listed - replaced.keys +
            replaced.filterValues { it != null }.mapValues { Entry(REGULAR.first(), "${it.value}") }
    }

    /** The paths of the files in the tree, including symbolic links. */
    val paths: List<String> get() = entries.keys.toList()

    /** The object ID of the file or the symbolic link at [path], or null without one. */
    fun id(path: String): String? = entries[path]?.id

    /** Whether the tree holds a file or a symbolic link at [path]. */
    operator fun contains(path: String): Boolean = path in entries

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

    /**
     * Those of [files] whose content in the working tree this tree holds, as it is or as Git would store it, such as
     * with LF line endings. The content of a symbolic link is its target. A file that Git cannot hash counts as not
     * held.
     */
    fun held(files: Collection<String>): Set<String> {
        val [links, regular] = files.filter { it in entries }.partition { Files.isSymbolicLink(root.resolve(it)) }
        val targets =
            links.filter { path ->
                val target = Files.readSymbolicLink(root.resolve(path)).toString().toByteArray()
                hash(listOf("--stdin"), target) == listOf(entries[path]?.id)
            }
        return buildSet {
            addAll(targets)
            addAll(same(regular))
            addAll(same(regular, "--no-filters"))
        }
    }

    private fun same(
        files: List<String>,
        vararg options: String
    ): List<String> {
        val ids = hash(listOf(*options, "--") + files)
        return files.zip(ids).filter { [path, id] -> entries[path]?.id == id }.map { it.first }
    }

    private fun hash(
        args: List<String>,
        input: ByteArray? = null
    ): List<String> =
        Git
            .exec(root, listOf("hash-object") + args, input)
            ?.takeIf { it.code == 0 }
            ?.text
            ?.lines()
            .orEmpty()

    private fun blob(id: String): ByteArray? =
        Git.exec(root, listOf("cat-file", "blob", id))?.takeIf { it.code == 0 }?.bytes

    private companion object {
        private val REGULAR = setOf("100644", "100755")
    }
}
