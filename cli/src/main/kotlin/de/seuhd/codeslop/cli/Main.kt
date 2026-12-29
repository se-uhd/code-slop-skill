package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.io.IOException
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.FileSystemException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val code = Cli(Terminal(System.out, System.err, Path.of("").toAbsolutePath(), System.`in`)).run(args.toList())
    exitProcess(code)
}

/** The standard streams and the working directory that the command line uses. */
class Terminal(
    val out: PrintStream,
    val err: PrintStream,
    val workingDir: Path,
    val input: InputStream
) {
    /** The directory that `--root` names, or else the top level of the worktree that contains the working directory. */
    fun root(options: Options): Path = roots(options).last()

    /** The directory of each `--root`, or else the top level of the worktree that contains the working directory. */
    fun roots(options: Options): List<Path> =
        options
            .values(ROOT)
            .map { workingDir.resolve(it).normalize() }
            .ifEmpty { listOf(Git.toplevel(workingDir) ?: workingDir) }
            .map { it.toRealPath() }
            .distinct()

    /** The configuration in the file that `--config` names relative to [root], or else that of [root]. */
    fun config(
        options: Options,
        root: Path
    ): Config = options.value(CONFIG)?.let { file -> Config.read(root.resolve(file), file) } ?: Config.load(root)

    /** Prints the findings and failures on stderr and the notes on stdout, and returns the exit code. */
    fun report(result: CheckResult): Int {
        result.issues.forEach { err.println(it) }
        result.failures.forEach { err.println(it) }
        result.notes.forEach { out.println(it) }
        return result.exitCode
    }

    companion object {
        /** The option that names the repository root. */
        const val ROOT = "--root"

        /** The option that names the configuration file. */
        const val CONFIG = "--config"

        /** The options of a command that reads a repository and its configuration file. */
        val REPOSITORY = setOf(ROOT, CONFIG)
    }
}

/** The code-slop command line. Each command returns one of the exit codes in [CheckResult]. */
class Cli(
    private val terminal: Terminal
) {
    fun run(args: List<String>): Int {
        val command = args.firstOrNull()
        return runCatching { run(command, args.drop(1)) }.getOrElse { failed(command, it) }
    }

    // ADR-017 exit code 1 stands for findings, so an error that ends a command gives exit code 2
    private fun failed(
        command: String?,
        error: Throwable
    ): Int {
        terminal.err.println(row("internal-error", "failed: $error", "code-slop $command"))
        return CheckResult.EXIT_FAILURE
    }

    private fun run(
        command: String?,
        rest: List<String>
    ): Int {
        val known = Commands.ALL.firstOrNull { it.name == command }
        return try {
            when {
                command == Options.HELP -> help(usageOfAll())
                command == VERSION -> help("code-slop ${BuildVersion.CURRENT}")
                known != null && Options.help(rest) -> help(known.page())
                known != null -> known.run(terminal, rest)
                else -> usage()
            }
        } catch (e: UsageException) {
            failure(command, e.kind, e.message)
        } catch (e: UnsafePathException) {
            failure(command, "unsafe-path", e.message)
        } catch (e: Toml.TomlException) {
            failure(command, "invalid-configuration", "the configuration is not valid TOML: ${e.message}")
        } catch (e: ConfigException) {
            failure(command, e.kind, e.message)
        } catch (e: IOException) {
            failure(command, "unreadable-file", describe(e))
        }
    }

    private fun failure(
        command: String?,
        kind: String,
        message: String
    ): Int {
        terminal.err.println(row(kind, message, "code-slop $command"))
        return CheckResult.EXIT_FAILURE
    }

    private fun describe(e: IOException): String =
        when (e) {
            is NoSuchFileException -> "${e.file}: no such file or directory"
            is FileSystemException -> "${e.file}: ${e.reason ?: e.javaClass.simpleName}"
            else -> e.message ?: e.javaClass.simpleName
        }

    private fun help(text: String): Int {
        terminal.out.println(text)
        return CheckResult.EXIT_CLEAN
    }

    private fun usage(): Int {
        terminal.err.println(usageOfAll())
        return CheckResult.EXIT_FAILURE
    }

    private fun usageOfAll(): String =
        buildList {
            addAll(listOf("Usage: code-slop <command> [options]", "", "Commands:"))
            addAll(Commands.ALL.flatMap { it.lines() })
            addAll(
                listOf(
                    "  $VERSION".padEnd(Command.SUMMARY_COLUMN) + " print the version",
                    "  ${Options.HELP}".padEnd(Command.SUMMARY_COLUMN) +
                        " print this usage, or the usage of the command before it",
                    "",
                    Command.OPTIONS
                )
            )
        }.joinToString("\n")

    private companion object {
        const val VERSION = "--version"
    }
}

/**
 * A command of the command line: its [name], the [synopsis] of its arguments, the [summary] of what it does, and
 * whether it takes the [options] of a repository and its configuration file, which its page then lists.
 */
class Command(
    val name: String,
    private val synopsis: String,
    private val summary: String,
    private val options: Boolean = true,
    val run: (Terminal, List<String>) -> Int
) {
    /** The lines of the command in the usage of all commands. */
    fun lines(): List<String> {
        val lines = synopsis.lines()
        val first = "  $name ${lines.first()}".trimEnd().padEnd(SUMMARY_COLUMN) + " $summary"
        return listOf(first) + lines.drop(1).map { "    $it" }
    }

    /** The usage of the command that `--help` after it prints. */
    fun page(): String {
        val lines = synopsis.lines()
        val usage = listOf("Usage: code-slop $name ${lines.first()}".trimEnd()) + lines.drop(1).map { "    $it" }
        val about = listOf("", summary.replaceFirstChar(Char::uppercaseChar) + ".")
        return buildList {
            addAll(usage)
            addAll(about)
            addAll(listOfNotNull(OPTIONS.takeIf { options }?.let { "\n$it" }))
        }.joinToString("\n")
    }

    companion object {
        /** The column at which the summary of a command starts in the usage of all commands. */
        const val SUMMARY_COLUMN = 58

        /** The options of the commands that read a repository and its configuration file. */
        const val OPTIONS =
            """
            Options of the commands that read the configuration file:
              --root <dir>     the repository root (default: the top level of the worktree that contains the
                               working directory)
              --config <file>  the configuration file (default: whichever of code-slop.toml, .code-slop.toml, and
                               config/code-slop.toml exists in the root)
            """.trimIndent()
    }
}
