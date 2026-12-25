package de.seuhd.codeslop.cli.util

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.listDirectoryEntries
import kotlin.random.Random

/**
 * The only code that turns a path from a configuration into a file below the repository root. code-slop resolves every
 * such path with [resolve] before it reads, writes, or deletes the file, so that a configuration cannot make it read or
 * change a file outside the repository. A [write] first removes each temporary file in the directory that no write
 * holds a lock on, such as one of a killed write. It takes a new temporary file when another write removed its own
 * before the lock, which each other write can do once. A JVM runs one [write] at a time, since Java refuses a second
 * lock of the same JVM on a file instead of waiting for it (docs/design/files.md).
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
     * The path of the file [path] relative to [root]. For an absolute path, it compares the real paths of the parent
     * directory and of the root, so that a symbolic link among their directories does not change the result.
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
     * Replaces the content of [file], or of the file that it links to, through a new temporary file in the same
     * directory and an atomic move, so that a command that reads the file never reads a partly written file. On POSIX,
     * the file gets [permissions], such as `rwxr-xr-x`, or else keeps its own, and a new file gets `rw-r--r--`.
     */
    @Synchronized
    fun write(
        file: Path,
        text: String,
        permissions: String? = null
    ) {
        val target = if (Files.exists(file)) file.toRealPath() else file.toAbsolutePath()
        val dir = Files.createDirectories(target.parent)
        val posix = "posix" in target.fileSystem.supportedFileAttributeViews()
        val mode =
            when {
                !posix -> null
                permissions != null -> PosixFilePermissions.fromString(permissions)
                Files.exists(target) -> Files.getPosixFilePermissions(target)
                else -> PosixFilePermissions.fromString(NEW_FILE_PERMISSIONS)
            }
        val bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text))
        dir.listDirectoryEntries("$TEMPORARY_PREFIX*$TEMPORARY_SUFFIX").forEach(::removeUnheld)
        var replaced: Path? = null
        while (replaced == null) replaced = replace(target, bytes, mode)
    }

    private fun replace(
        target: Path,
        bytes: ByteBuffer,
        mode: Set<PosixFilePermission>?
    ): Path? {
        val temporary = target.resolveSibling("$TEMPORARY_PREFIX${Random.nextLong(Long.MAX_VALUE)}$TEMPORARY_SUFFIX")
        return FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { channel ->
            try {
                channel.lock()
                if (Files.exists(temporary)) move(channel, temporary, target, bytes, mode) else null
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    private fun move(
        channel: FileChannel,
        temporary: Path,
        target: Path,
        bytes: ByteBuffer,
        mode: Set<PosixFilePermission>?
    ): Path {
        mode?.let { Files.setPosixFilePermissions(temporary, it) }
        while (bytes.hasRemaining()) channel.write(bytes)
        return Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun removeUnheld(left: Path): Boolean =
        runCatching {
            FileChannel.open(left, StandardOpenOption.READ).use { channel ->
                channel.tryLock(0, Long.MAX_VALUE, true) != null && Files.deleteIfExists(left)
            }
        }.getOrDefault(false)

    private const val NEW_FILE_PERMISSIONS = "rw-r--r--"
    private const val TEMPORARY_PREFIX = ".code-slop-write-"
    private const val TEMPORARY_SUFFIX = ".tmp"
}

/** A path from a configuration that leads out of the repository. */
class UnsafePathException(
    override val message: String
) : IllegalArgumentException(message)
