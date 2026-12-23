package de.seuhd.codeslop.cli.support

import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.nio.file.Files

private const val PROCESS_START = "jdk.ProcessStart"

/**
 * The result of [action] and the command of each process that the JVM starts while [action] runs, as the JFR event
 * `jdk.ProcessStart` records it. A test of code that starts Git bounds their number, which load cannot change.
 */
fun <T> withProcessStarts(action: () -> T): Pair<T, List<String>> {
    val file = Files.createTempFile("code-slop-processes", ".jfr")
    return try {
        // External: https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/unix/native/libjava/childproc.c the
        // JVM looks a command up on its own PATH ("parent's, not child's"), so a wrapper of git on the PATH would need
        // a new JVM, and JFR records each process that the JVM starts instead
        Recording().use { recording ->
            recording.enable(PROCESS_START)
            recording.start()
            val result = action()
            recording.stop()
            recording.dump(file)
            val events = RecordingFile.readAllEvents(file).filter { it.eventType.name == PROCESS_START }
            result to events.map { it.getString("command") }
        }
    } finally {
        Files.deleteIfExists(file)
    }
}
