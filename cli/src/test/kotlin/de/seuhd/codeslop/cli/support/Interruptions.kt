package de.seuhd.codeslop.cli.support

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The command that runs a JVM with the classes of the test JVM and [args], the main class first. */
fun javaProcess(args: List<String>): ProcessBuilder {
    val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
    return ProcessBuilder(listOf(java, "-cp", System.getProperty("java.class.path")) + args)
}

/**
 * Starts the process of this builder and kills it at once when [dir] holds an entry that [left] accepts, as a signal
 * ends a run. Returns those entries after the kill, or none when the process ends first or runs past [seconds].
 */
fun ProcessBuilder.killedWhen(
    dir: Path,
    seconds: Long,
    left: (String) -> Boolean
): List<String> {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    val process = startQuietly()
    try {
        while (process.isAlive && System.nanoTime() < end && names(dir).none(left)) Thread.onSpinWait()
    } finally {
        process.destroyForcibly().waitFor()
    }
    return names(dir).filter(left)
}

/**
 * Starts the process of this builder, runs [action] once [dir] holds an entry that [ready] accepts, and waits for the
 * process. Returns the result and the exit code, or null when the process ends first or runs past [seconds].
 */
fun <T : Any> ProcessBuilder.whileRunning(
    dir: Path,
    seconds: Long,
    ready: (String) -> Boolean,
    action: () -> T
): Pair<T, Int>? {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    val process = startQuietly()
    try {
        while (process.isAlive && System.nanoTime() < end && names(dir).none(ready)) Thread.onSpinWait()
        if (!process.isAlive || names(dir).none(ready)) return null
        val result = action()
        return result
            .takeIf { process.waitFor(end - System.nanoTime(), TimeUnit.NANOSECONDS) }
            ?.let { it to process.exitValue() }
    } finally {
        process.destroyForcibly().waitFor()
    }
}

private fun ProcessBuilder.startQuietly(): Process =
    redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().also {
        it.outputStream.close()
    }

private fun names(dir: Path): List<String> {
    val entries = if (Files.isDirectory(dir)) Files.list(dir).use { files -> files.toList() } else emptyList()
    return entries.map { "${it.fileName}" }
}
