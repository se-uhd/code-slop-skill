package de.seuhd.codeslop.cli.lang.shell

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Runs shfmt, the shell parser of mvdan/sh, to read a shell file as a syntax tree in JSON (`shfmt --to-json`), and
 * stops it after [TIMEOUT_SECONDS]. The release pins the version in [VERSION], which `mise.toml` installs.
 */
object Shfmt {
    const val VERSION = "3.15.0"

    /** The name of the executable on the PATH. */
    const val EXECUTABLE = "shfmt"

    // ADR-029 shfmt stops after 60 seconds
    private const val TIMEOUT_SECONDS = 60L

    // External: https://github.com/mvdan/sh/blob/v3.15.0/syntax/parser.go a ParseError names the file, the line, and
    // the column, with ? for a number that is too large for a position
    private val PARSE_ERROR = Regex(""":(?:\d+|\?):(?:\d+|\?): """)

    /** The syntax tree as JSON, or the [failure] with its [cause]. */
    class Output(
        val json: String?,
        val failure: String?,
        val cause: Cause? = null
    )

    /** Why shfmt gives no syntax tree of a text. Only [UNPARSED] depends on the text (ADR 029). */
    enum class Cause {
        /** The PATH has no shfmt. */
        MISSING,

        /** The run of shfmt failed, such as on an input error, or it did not finish. */
        FAILED,

        /** shfmt cannot parse the text. */
        UNPARSED
    }

    /**
     * The syntax tree of [text], the content of the file at [path], which names the file in a message of shfmt. The
     * files of the run are in a new folder of [temporary], by default the temporary folder of the JVM.
     */
    fun read(
        path: String,
        text: String,
        executable: String = EXECUTABLE,
        seconds: Long = TIMEOUT_SECONDS,
        temporary: Path? = null
    ): Output {
        var directory: Path? = null
        return try {
            val prefix = "code-slop-shfmt"
            val created = temporary?.let { Files.createTempDirectory(it, prefix) } ?: Files.createTempDirectory(prefix)
            val folder = created.also { directory = it }
            Files.write(folder.resolve("input"), text.toByteArray())
            run(listOf(executable, "--to-json", "-ln", dialect(path, text), "--filename", path), folder, seconds)
        } catch (e: IOException) {
            Output(null, "the input or the output of shfmt failed: ${e.message}", Cause.FAILED)
        } finally {
            directory?.let { folder ->
                listOf("input", "output", "errors").forEach { Files.deleteIfExists(folder.resolve(it)) }
                Files.deleteIfExists(folder)
            }
        }
    }

    private fun run(
        command: List<String>,
        folder: Path,
        seconds: Long
    ): Output {
        val missing = "${command.first()} is not on the PATH. Install shfmt $VERSION, such as with mise"
        val process = start(command, folder) ?: return Output(null, missing, Cause.MISSING)
        val finished = process.waitFor(seconds, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly().waitFor()
        val errors = Files.readString(folder.resolve("errors"))
        val message = errors.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        val cause = if (PARSE_ERROR.containsMatchIn(errors)) Cause.UNPARSED else Cause.FAILED
        return when {
            !finished -> Output(null, "shfmt did not finish within $seconds seconds", Cause.FAILED)
            process.exitValue() == 0 -> Output(Files.readString(folder.resolve("output")), null)
            else -> Output(null, message ?: "shfmt exited with ${process.exitValue()}", cause)
        }
    }

    private fun start(
        command: List<String>,
        folder: Path
    ): Process? =
        try {
            ProcessBuilder(command)
                .redirectInput(folder.resolve("input").toFile())
                .redirectOutput(folder.resolve("output").toFile())
                .redirectError(folder.resolve("errors").toFile())
                .start()
        } catch (_: IOException) {
            null
        }

    /**
     * The dialect of shfmt for the file at [path] with [text]: `bats` for a `.bats` file or a shebang that runs bats,
     * `zsh` for a `.zsh` file or a shebang that runs zsh, and `bash` for any other file.
     */
    fun dialect(
        path: String,
        text: String
    ): String {
        val interpreter = interpreter(text.lineSequence().first())
        return when {
            path.endsWith(".bats") || interpreter == "bats" -> "bats"
            path.endsWith(".zsh") || interpreter == "zsh" -> "zsh"
            else -> "bash"
        }
    }

    // External: https://www.gnu.org/software/coreutils/manual/html_node/env-invocation.html the program that a shebang
    // runs, after env and its options, such as bats in #!/usr/bin/env -S bats --tap
    private fun interpreter(line: String): String? {
        val words = line.removePrefix("#!").trim().split(Regex("""\s+"""))
        val first = words.first().substringAfterLast('/')
        val program = if (first == "env") words.drop(1).firstOrNull { !it.startsWith("-") } else first
        return program?.substringAfterLast('/')?.takeIf { line.startsWith("#!") }
    }
}
