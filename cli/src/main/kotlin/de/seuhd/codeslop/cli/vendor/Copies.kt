package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.invariantSeparatorsPathString

internal class Copies(
    root: Path
) {
    private val root: Path = runCatching { root.toRealPath() }.getOrDefault(root)

    private fun file(path: String): Path = RepositoryPaths.resolve(root, path, "the vendored path")

    fun exists(path: String): Boolean = Files.exists(file(path), LinkOption.NOFOLLOW_LINKS)

    fun isFile(path: String): Boolean = Files.isRegularFile(file(path), LinkOption.NOFOLLOW_LINKS)

    fun hash(path: String): String = sha256(Files.readAllBytes(file(path)))

    fun text(path: String): String = Files.readString(file(path))

    fun isExecutable(path: String): Boolean = Files.isExecutable(file(path))

    fun isCurrent(
        path: String,
        text: String
    ): Boolean = isFile(path) && hash(path) == sha256(text) && (!isScript(path) || isExecutable(path))

    fun write(
        path: String,
        text: String
    ) = RepositoryPaths.write(file(path), text, if (isScript(path)) EXECUTABLE else null)

    fun delete(path: String) {
        val file = file(path)
        Files.delete(file)
        var dir = file.parent
        while (dir != root && Files.list(dir).use { !it.findAny().isPresent }) {
            Files.delete(dir)
            dir = dir.parent
        }
    }

    fun list(dir: String): List<String> {
        val start = file(dir)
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

        fun isScript(path: String): Boolean = path.endsWith(".sh") || path.substringAfterLast('/') == Layout.PRE_PUSH

        fun sha256(text: String): String = sha256(text.toByteArray())

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { HEX.format(it) }
    }
}
