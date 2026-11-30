package de.seuhd.codeslop.cli.util

import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The one place that turns a path from a configuration or a manifest into a file below the root of a repository. Every
 * such path goes through [resolve] before code-slop reads, writes, or deletes the file, so that a configuration or a
 * manifest cannot make code-slop touch a file outside the repository.
 */
object RepositoryPaths {
    /** Why [path] is not a relative path without empty, `.`, or `..` segments, or null when it is one. */
    fun problem(path: String): String? {
        val absolute =
            try {
                Path.of(path).isAbsolute
            } catch (_: InvalidPathException) {
                true
            }
        return when {
            path.isEmpty() -> "is empty"
            absolute || path.startsWith("/") || '\\' in path -> "is not a relative path"
            path.split('/').any { it.isEmpty() || it == "." || it == ".." } -> "has an empty, a '.', or a '..' segment"
            else -> null
        }
    }

    /**
     * The path of the file [path] relative to [root]. An absolute path counts by the real paths of its directory and of
     * the root, so that a path through a symbolic link to a directory of the root names the same file.
     */
    fun relative(
        root: Path,
        path: Path
    ): String {
        if (!path.isAbsolute) return path.normalize().invariantSeparatorsPathString
        val file = runCatching { path.parent.toRealPath().resolve(path.fileName) }.getOrDefault(path)
        val base = runCatching { root.toRealPath() }.getOrDefault(root)
        return base.relativize(file).normalize().invariantSeparatorsPathString
    }

    /** The first symbolic link on the way from [root] to the relative [path], relative to the root, or null. */
    fun link(
        root: Path,
        path: String
    ): String? =
        path
            .split('/')
            .runningReduce { parent, segment -> "$parent/$segment" }
            .firstOrNull { Files.isSymbolicLink(root.resolve(it)) }

    /**
     * The file at [path] below [root]. Throws [UnsafePathException], which names [key], such as `[tests] baseline`,
     * when the path is not relative or when a symbolic link on its way leads out of the root.
     */
    fun resolve(
        root: Path,
        path: String,
        key: String
    ): Path {
        problem(path)?.let { throw UnsafePathException("$key = \"$path\" $it.") }
        val realRoot = root.toRealPath()
        val file = realRoot.resolve(path)
        var existing: Path = file
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) existing = existing.parent
        val real =
            try {
                existing.toRealPath()
            } catch (_: IOException) {
                null
            }
        if (real == null || !real.startsWith(realRoot)) {
            throw UnsafePathException("$key = \"$path\" leads out of the repository through a symbolic link.")
        }
        return file
    }

    /**
     * Replaces the content of [file], or of the file that it links to, through a temporary file in the same directory
     * and an atomic move, so that a reader never sees half a file. On a POSIX file system, the file gets [permissions],
     * such as `rwxr-xr-x`, or keeps its own, and a new file gets `rw-r--r--`.
     */
    fun write(
        file: Path,
        text: String,
        permissions: String? = null
    ) {
        val target = if (Files.exists(file)) file.toRealPath() else file.toAbsolutePath()
        Files.createDirectories(target.parent)
        val posix = "posix" in target.fileSystem.supportedFileAttributeViews()
        val mode =
            when {
                !posix -> null
                permissions != null -> PosixFilePermissions.fromString(permissions)
                Files.exists(target) -> Files.getPosixFilePermissions(target)
                else -> PosixFilePermissions.fromString(NEW)
            }
        val temporary = Files.createTempFile(target.parent, ".code-slop-", ".tmp")
        try {
            Files.writeString(temporary, text)
            mode?.let { Files.setPosixFilePermissions(temporary, it) }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private const val NEW = "rw-r--r--"
}

/** A path from a configuration or a manifest that leads out of the repository. */
class UnsafePathException(
    message: String
) : IllegalArgumentException(message)
