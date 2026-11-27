package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.vendor.Vendor
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(Cli(System.out, System.err).run(args.toList()))
}

/** The command line of code-slop. Each subcommand returns the exit code of [CheckResult]. */
class Cli(
    private val out: PrintStream,
    private val err: PrintStream,
    private val workingDir: Path = Path.of("").toAbsolutePath(),
    private val input: InputStream = System.`in`
) {
    fun run(args: List<String>): Int {
        val command = args.firstOrNull()
        val rest = args.drop(1)
        val check = command?.let { Checks.byName(it) }
        return try {
            when {
                command == "--version" || command == "version" -> version()
                command == "hook" -> hook(rest)
                command == "scan-tests" -> scanTests(rest)
                command == "vendor" -> vendor(rest)
                check != null -> runCheck(check.name, rest)
                else -> usage()
            }
        } catch (e: UsageException) {
            err.println("code-slop $command: ${e.message}")
            CheckResult.EXIT_FAILURE
        } catch (e: Toml.TomlException) {
            err.println("code-slop $command: the configuration is not valid TOML: ${e.message}")
            CheckResult.EXIT_FAILURE
        }
    }

    private fun version(): Int {
        out.println("code-slop $VERSION")
        return CheckResult.EXIT_CLEAN
    }

    private fun usage(): Int {
        err.println(
            """
            Usage: code-slop <command> [options]

            Commands:
              check-commit [--range <range> | --message-file <file>]  check commit messages
              check-markdown [<file>...]                               check Markdown files
              check-comments [<file>...]                               check the comments of code files
              scan-tests [<file>...]                                   scan test files for the test catalog
                [--candidates] [--create-baseline | --update-baseline | --check-baseline-against <rev>]
                [--update-follows]
              hook [--root <dir>]                                      dispatch a hook event from stdin
              vendor [--check]                                         copy the skills and launchers into a repository
              --version                                                print the version

            Options of every check:
              --root <dir>     the root of the repository (default: the worktree of the working directory)
              --config <file>  the configuration (default: code-slop.toml in the root)
            """.trimIndent()
        )
        return CheckResult.EXIT_FAILURE
    }

    private fun hook(args: List<String>): Int {
        val options = Options.parse(args, valued = setOf("--root"))
        val project = options.value("--root")?.let { workingDir.resolve(it).normalize() }
        val event =
            HookEvent.parse(input.readBytes().toString(Charsets.UTF_8), workingDir) ?: return CheckResult.EXIT_CLEAN
        val output = Dispatcher(project).handle(event)
        if (output.stdout.isNotEmpty()) out.println(output.stdout)
        if (output.stderr.isNotEmpty()) err.println(output.stderr)
        return output.exitCode
    }

    private fun scanTests(args: List<String>): Int {
        val options =
            Options.parse(
                args,
                valued = setOf("--root", "--config", "--check-baseline-against"),
                known = setOf("--candidates", "--create-baseline", "--update-baseline", "--update-follows")
            )
        val root = root(options)
        return ScanTestsCommand(root, config(options, root), out, err).run(options)
    }

    private fun vendor(args: List<String>): Int {
        val options = Options.parse(args, valued = setOf("--root", "--config"), known = setOf("--check"))
        val root = root(options)
        val vendor = Vendor(root, config(options, root), version = VERSION)
        val result = if (options.flag("--check")) vendor.check() else vendor.write()
        report(result)
        return result.exitCode
    }

    private fun root(options: Options): Path =
        (options.value("--root")?.let { workingDir.resolve(it).normalize() } ?: defaultRoot()).toRealPath()

    private fun config(
        options: Options,
        root: Path
    ): Config =
        options.value("--config")?.let { file ->
            val path = root.resolve(file)
            Config(Toml.parse(path.toFile().readText()), path)
        } ?: Config.load(root)

    private fun runCheck(
        name: String,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--config", "--range", "--message-file"))
        val root = options.value("--root")?.let { workingDir.resolve(it).normalize() } ?: defaultRoot()
        val config =
            options.value("--config")?.let { file ->
                val path = root.resolve(file)
                Config(Toml.parse(path.toFile().readText()), path)
            } ?: Config.load(root)
        val target =
            when {
                options.value("--range") != null -> {
                    CheckTarget.Commits(options.value("--range")!!)
                }

                options.value("--message-file") != null -> {
                    CheckTarget.MessageFile(workingDir.resolve(options.value("--message-file")!!))
                }

                else -> {
                    CheckTarget.Files(options.positional.map { Path.of(it) })
                }
            }
        val result = Checks.byName(name)!!.check(CheckRequest(root, config, target))
        report(result)
        return result.exitCode
    }

    private fun report(result: CheckResult) {
        result.violations.forEach { err.println(it) }
        result.failures.forEach { err.println(it) }
        result.notes.forEach { out.println(it) }
    }

    private fun defaultRoot(): Path = Git.toplevel(workingDir) ?: workingDir

    companion object {
        val VERSION: String = Cli::class.java.`package`?.implementationVersion ?: "development"
    }
}

/** An error in the arguments of a subcommand. */
class UsageException(
    message: String
) : IllegalArgumentException(message)

/** The options and positional arguments of a subcommand. */
class Options(
    private val values: Map<String, String>,
    private val flags: Set<String>,
    val positional: List<String>
) {
    fun value(name: String): String? = values[name]

    fun flag(name: String): Boolean = name in flags

    companion object {
        /** Parses [args], where the options in [valued] take a value and every other `--option` is a flag. */
        fun parse(
            args: List<String>,
            valued: Set<String> = emptySet(),
            known: Set<String> = emptySet()
        ): Options {
            val values = linkedMapOf<String, String>()
            val flags = linkedSetOf<String>()
            val positional = mutableListOf<String>()
            var i = 0
            var onlyPositional = false
            while (i < args.size) {
                val arg = args[i]
                when {
                    onlyPositional || !arg.startsWith("--") -> {
                        positional += arg
                    }

                    arg == "--" -> {
                        onlyPositional = true
                    }

                    arg.contains('=') && arg.substringBefore('=') in valued -> {
                        values[arg.substringBefore('=')] = arg.substringAfter('=')
                    }

                    arg in valued -> {
                        values[arg] = args.getOrNull(i + 1) ?: throw UsageException("$arg needs a value")
                        i++
                    }

                    known.isEmpty() || arg in known -> {
                        flags += arg
                    }

                    else -> {
                        throw UsageException("unknown option $arg")
                    }
                }
                i++
            }
            return Options(values, flags, positional)
        }
    }
}
