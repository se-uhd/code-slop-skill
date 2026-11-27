package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The files of a vendored copy below the root of a repository, by their path relative to the root. The callers pass
 * only paths that [RepositoryPaths] accepts and that have no symbolic link on their way from the root.
 */
internal class Copies(
    private val root: Path
) {
    fun exists(path: String): Boolean = Files.exists(root.resolve(path), LinkOption.NOFOLLOW_LINKS)

    fun isFile(path: String): Boolean = Files.isRegularFile(root.resolve(path), LinkOption.NOFOLLOW_LINKS)

    fun hash(path: String): String = sha256(Files.readAllBytes(root.resolve(path)))

    fun isExecutable(path: String): Boolean = Files.isExecutable(root.resolve(path))

    /** Whether the file at [path] holds [text], and is executable when it is a shell script. */
    fun isCurrent(
        path: String,
        text: String
    ): Boolean = isFile(path) && hash(path) == sha256(text) && (!isScript(path) || isExecutable(path))

    fun write(
        path: String,
        text: String
    ) = RepositoryPaths.write(root.resolve(path), text, if (isScript(path)) EXECUTABLE else null)

    /** Deletes the file at [path] and each directory above it that becomes empty, up to the root. */
    fun delete(path: String) {
        val file = root.resolve(path)
        Files.delete(file)
        var dir = file.parent
        while (dir != root && Files.list(dir).use { !it.findAny().isPresent }) {
            Files.delete(dir)
            dir = dir.parent
        }
    }

    /** Every file and symbolic link below the directory [dir], or none when [dir] is no directory. */
    fun list(dir: String): List<String> {
        val start = root.resolve(dir)
        if (!Files.isDirectory(start, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return Files.walk(start).use { paths ->
            paths
                .filter { !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                .map { root.relativize(it).invariantSeparatorsPathString }
                .toList()
        }
    }

    companion object {
        private const val EXECUTABLE = "rwxr-xr-x"
        private const val HEX = "%02x"

        fun isScript(path: String): Boolean = path.endsWith(".sh")

        fun sha256(text: String): String = sha256(text.toByteArray())

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { HEX.format(it) }
    }
}
