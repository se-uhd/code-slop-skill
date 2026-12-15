package de.seuhd.codeslop.cli.hook

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** The hook state files in the code-slop directory, which hook calls that run in parallel share. */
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

    /** Replaces [file] with [text] in one atomic move, so that a reader never sees a partly written file. */
    fun replace(
        file: Path,
        text: String
    ) {
        val temporary = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        Files.writeString(temporary, text)
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
