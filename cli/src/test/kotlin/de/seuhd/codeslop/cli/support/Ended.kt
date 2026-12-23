package de.seuhd.codeslop.cli.support

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The exit code of a process that ended, and the text of its standard output and of its standard error. */
class Ended(
    val code: Int,
    val output: String,
    val error: String
)

/**
 * Runs the process of this builder with [input] as its whole standard input and its output in files, so that it never
 * waits for a reader. At [seconds], kills the process and its descendants and fails with the output so far.
 */
fun ProcessBuilder.finish(
    seconds: Long,
    input: String = ""
): Ended = begin(input).finish(seconds)

/** Starts the process of this builder with its input and output in files as [finish] does, without waiting for it. */
fun ProcessBuilder.begin(input: String = ""): Running {
    val dir = Files.createTempDirectory("code-slop-process")
    try {
        val process =
            redirectInput(Files.writeString(dir.resolve("input"), input).toFile())
                .redirectOutput(dir.resolve(OUTPUT).toFile())
                .redirectError(dir.resolve(ERROR).toFile())
                .start()
        return Running(process, dir, command())
    } catch (e: IOException) {
        dir.toFile().deleteRecursively()
        throw e
    }
}

/**
 * A process that [begin] started, with its files. [finish] waits for its end, and [close] kills it and its descendants
 * when it still runs, so that a test that starts several processes ends each of them.
 */
class Running(
    private val process: Process,
    private val dir: Path,
    private val command: List<String>
) : AutoCloseable {
    /** The handle of the process. */
    val handle: ProcessHandle get() = process.toHandle()

    /** Waits up to [seconds] for the end of the process, then does what [ProcessBuilder.finish] does. */
    fun finish(seconds: Long): Ended {
        try {
            val ended = process.waitFor(seconds, TimeUnit.SECONDS)
            if (!ended) stop()
            val result = Ended(process.waitFor(), text(dir.resolve(OUTPUT)), text(dir.resolve(ERROR)))
            check(ended) { "$command did not end within $seconds seconds: ${result.output}${result.error}" }
            return result
        } finally {
            close()
        }
    }

    override fun close() {
        if (process.isAlive) stop()
        dir.toFile().deleteRecursively()
    }

    private fun stop() {
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly().waitFor()
    }
}

private const val OUTPUT = "output"
private const val ERROR = "error"

private fun text(file: Path): String = Files.readAllBytes(file).toString(Charsets.UTF_8)
