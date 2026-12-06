package de.seuhd.codeslop.cli.hook

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** The files of the state of the hooks in the directory of code-slop, which the hooks of parallel calls share. */
object StateFiles {
    /**
     * Runs [action] under the lock on the file [lock] of the directory [dir], which it creates. The lock lasts until
     * the channel of the file closes.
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

    /** Replaces the file [file] with [text] in one step, so that a reader never sees a part of it. */
    fun replace(
        file: Path,
        text: String
    ) {
        val temporary = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        Files.writeString(temporary, text)
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
