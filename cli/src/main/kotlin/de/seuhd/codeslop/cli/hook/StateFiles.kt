package de.seuhd.codeslop.cli.hook

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** The state files in the code-slop folder, which commands that run in parallel share. */
object StateFiles {
    /**
     * Creates [dir] and runs [action] while it holds a lock on the file [lock] in [dir]. The lock lasts until the file
     * channel closes.
     */
    fun <T> locked(
        dir: Path,
        lock: String,
        action: () -> T
    ): T {
        Files.createDirectories(dir)
        return FileChannel.open(dir.resolve(lock), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock()
            action()
        }
    }

    /**
     * Replaces [file] with [text] through the file `<file>.tmp` and one atomic move, so that a command that reads the
     * file never reads a partly written file. The next call replaces a `<file>.tmp` that an interrupted call left, and
     * a failed call removes it. The caller holds a lock for [file], because all calls write the same `<file>.tmp`.
     */
    fun replace(
        file: Path,
        text: String
    ) {
        val temporary = file.resolveSibling("${file.fileName}.tmp")
        try {
            Files.writeString(temporary, text)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
