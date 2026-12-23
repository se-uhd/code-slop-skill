package de.seuhd.codeslop.cli.util

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

/** Reads the content of blobs with `git cat-file --batch`. */
object GitBlobs {
    // External: https://github.com/git/git/blob/v2.54.0/xdiff-interface.c#L197-L203 buffer_is_binary: a NUL in the
    // first 8,000 bytes
    private const val FIRST_FEW_BYTES = 8000

    /**
     * The blobs of [ids] that Git counts as binary by their content, with a NUL in their first 8,000 bytes, or null
     * when Git fails or lacks a blob. Git reads the IDs from a file, and its output is read as a stream, so that only
     * the first bytes of a large blob are held in memory.
     */
    fun binary(
        dir: Path,
        ids: Collection<String>
    ): Set<String>? {
        val distinct = ids.distinct()
        val input = Files.createTempFile("code-slop-git", ".in")
        return try {
            Files.writeString(input, distinct.joinToString("") { "$it\n" })
            try {
                val process =
                    ProcessBuilder(listOf("git", "-C", dir.toString(), "cat-file", "--batch"))
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .redirectInput(input.toFile())
                        .start()
                try {
                    // External: https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Process.html
                    // getInputStream: the JDK buffers the stream, so the header needs no second buffer
                    process.inputStream.use { stream -> distinct.filter { binary(stream) ?: return@use null }.toSet() }
                } finally {
                    process.waitFor()
                }
            } catch (_: IOException) {
                null
            }
        } finally {
            Files.deleteIfExists(input)
        }
    }

    // External: https://git-scm.com/docs/git-cat-file#BATCH_OUTPUT git cat-file --batch writes "<id> <type> <size>",
    // the content, and a line feed per object
    private fun binary(stream: InputStream): Boolean? {
        val header = generateSequence { stream.read().takeIf { it != -1 && it != '\n'.code } }
        val size =
            header
                .map(Int::toChar)
                .joinToString("")
                .substringAfterLast(' ')
                .toLongOrNull() ?: return null
        val start = stream.readNBytes(minOf(size, FIRST_FEW_BYTES.toLong()).toInt())
        stream.skipNBytes(size - start.size)
        return if (stream.read() == '\n'.code) start.contains(0) else null
    }
}
