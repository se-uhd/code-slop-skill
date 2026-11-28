package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogCheck
import de.seuhd.codeslop.cli.catalog.CatalogDocs
import de.seuhd.codeslop.cli.catalog.Implementations
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.hook.HookOutput
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import de.seuhd.codeslop.cli.mutation.pit.PitTargets
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.vendor.Vendor
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val code = Cli(Terminal(System.out, System.err, Path.of("").toAbsolutePath(), System.`in`)).run(args.toList())
    exitProcess(code)
}

/** The streams and the working directory of the command line. */
class Terminal(
    val out: PrintStream,
    val err: PrintStream,
    val workingDir: Path,
    val input: InputStream
) {
    /** The root of `--root`, or the worktree of the working directory. */
    fun root(options: Options): Path =
        (options.value("--root")?.let { workingDir.resolve(it).normalize() } ?: Git.toplevel(workingDir) ?: workingDir)
            .toRealPath()

    /** The configuration of `--config`, or of the repository at [root]. */
    fun config(
        options: Options,
        root: Path
    ): Config =
        options.value("--config")?.let { file ->
            val path = root.resolve(file)
            Config(Toml.parse(path.toFile().readText()), path)
        } ?: Config.load(root)

    /** Prints the violations and failures on stderr and the notes on stdout, and returns the exit code. */
    fun report(result: CheckResult): Int {
        result.violations.forEach { err.println(it) }
        result.failures.forEach { err.println(it) }
        result.notes.forEach { out.println(it) }
        return result.exitCode
    }
}

/**
 * The command line of code-slop. Each subcommand returns the exit code of [CheckResult]. When `hook` cannot handle an
 * event, it prints one line and returns 1, which no agent reads as a block.
 */
class Cli(
    private val terminal: Terminal
) {
    fun run(args: List<String>): Int {
        val command = args.firstOrNull()
        val rest = args.drop(1)
        return try {
            when (command) {
                "--version", "version" -> CheckResult.EXIT_CLEAN.also { terminal.out.println("code-slop $VERSION") }
                "hook" -> hook(rest)
                "scan-tests" -> Commands.scanTests(terminal, rest)
                "vendor" -> Commands.vendor(terminal, rest)
                "mutation" -> Commands.mutation(terminal, rest)
                "catalog" -> Commands.catalog(terminal, rest)
                else -> Checks.byName(command.orEmpty())?.let { Commands.check(terminal, it.name, rest) } ?: usage()
            }
        } catch (e: UsageException) {
            terminal.err.println("code-slop $command: ${e.message}")
            CheckResult.EXIT_FAILURE
        } catch (e: UnsafePathException) {
            terminal.err.println("code-slop $command: ${e.message}")
            CheckResult.EXIT_FAILURE
        } catch (e: Toml.TomlException) {
            terminal.err.println("code-slop $command: the configuration is not valid TOML: ${e.message}")
            CheckResult.EXIT_FAILURE
        }
    }

    private fun hook(args: List<String>): Int {
        val options = Options.parse(args, valued = setOf("--root"))
        val project = options.value("--root")?.let { terminal.workingDir.resolve(it).normalize() }
        val text = terminal.input.readBytes().toString(Charsets.UTF_8)
        val event = HookEvent.parse(text, terminal.workingDir) ?: return CheckResult.EXIT_CLEAN
        val output =
            runCatching { Dispatcher(project).handle(event) }.getOrElse { e ->
                if (e is Toml.TomlException) throw e
                HookOutput(CheckResult.EXIT_FAILURE, stderr = "code-slop hook: ${e.javaClass.simpleName}: ${e.message}")
            }
        if (output.stdout.isNotEmpty()) terminal.out.println(output.stdout)
        if (output.stderr.isNotEmpty()) terminal.err.println(output.stderr)
        return output.exitCode
    }

    private fun usage(): Int {
        terminal.err.println(USAGE)
        return CheckResult.EXIT_FAILURE
    }

    companion object {
        val VERSION: String = Cli::class.java.`package`?.implementationVersion ?: "development"

        private val USAGE =
            """
            Usage: code-slop <command> [options]

            Commands:
              check-commit [--range <range> | --message-file <file>]  check commit messages
              check-markdown [--fix] [--only rule-index] [<file>...]   check Markdown files
              check-comments [--drafts] [<file>...]                    check the comments of code files
              scan-tests [<file>...]                                   scan test files against the test catalog
                [--candidates] [--create-baseline | --update-baseline | --check-baseline-against <rev>]
                [--update-follows] [--list]
              hook [--root <dir>]                                      dispatch a hook event from stdin
              vendor [--check | --force]                               copy the skills and launchers into a repository
              mutation --tool <tool> <report>                          summarize the report of a mutation tool
                [--targets --since <rev> [--project <dir>] [--include | --exclude | --ignore <glob>,...]]
              catalog (--check | --write-docs) [--root <dir>]          check the layers of a checkout of code-slop
              --version                                                print the version

            Options of the checks, scan-tests, and vendor:
              --root <dir>     the root of the repository (default: the worktree of the working directory)
              --config <file>  the configuration (default: code-slop.toml in the root)
            """.trimIndent()
    }
}

private object Commands {
    private val TARGET_OPTIONS = setOf("--since", "--project", "--include", "--exclude", "--ignore", "--root")

    fun check(
        terminal: Terminal,
        name: String,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--config", "--range", "--message-file", "--only"))
        val root = terminal.root(options)
        val range = options.value("--range")
        val messageFile = options.value("--message-file")
        val target =
            when {
                range != null -> CheckTarget.Commits(range)
                messageFile != null -> CheckTarget.MessageFile(terminal.workingDir.resolve(messageFile))
                else -> CheckTarget.Files(options.positional.map { Path.of(it) })
            }
        val request =
            CheckRequest(
                root,
                terminal.config(options, root),
                target,
                fix = options.flag("--fix"),
                only = options.value("--only"),
                drafts = options.flag("--drafts")
            )
        return terminal.report(Checks.byName(name)!!.check(request))
    }

    fun scanTests(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options =
            Options.parse(
                args,
                valued = setOf("--root", "--config", "--check-baseline-against"),
                known =
                    setOf("--candidates", "--create-baseline", "--update-baseline", "--update-follows", "--list")
            )
        val root = terminal.root(options)
        return ScanTestsCommand(root, terminal.config(options, root), terminal.out, terminal.err).run(options)
    }

    fun vendor(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--config"), known = setOf("--check", "--force"))
        val root = terminal.root(options)
        val vendor =
            Vendor(root, terminal.config(options, root), version = Cli.VERSION, force = options.flag("--force"))
        return terminal.report(if (options.flag("--check")) vendor.check() else vendor.write())
    }

    fun catalog(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root"), known = setOf("--check", "--write-docs"))
        val root = terminal.root(options)
        val resources = Resources.repository(root)
        val words = AvoidedWords.from(terminal.config(options, root))
        val check =
            CatalogCheck(resources, Detectors.all, MutationAdapters.all, Languages.all, Implementations(root), words)
        return if (options.flag("--write-docs")) {
            val docs = CatalogDocs(Catalog.load(resources), Profile.load(resources), Detectors.all, resources)
            docs.render().forEach { (path, text) ->
                Files.createDirectories(root.resolve(path).parent)
                Files.writeString(root.resolve(path), text)
            }
            CheckResult.EXIT_CLEAN
        } else {
            val documents = Resources(root).list("docs/catalog").mapKeys { "docs/catalog/${it.key}" }
            terminal.report(check.check(documents))
        }
    }

    fun mutation(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--tool") + TARGET_OPTIONS)
        val tools = MutationAdapters.all.joinToString(", ") { it.tool }
        val adapter =
            options.value("--tool")?.let { MutationAdapters.byTool(it) }
                ?: throw UsageException("--tool is one of $tools")
        val report = options.positional.singleOrNull() ?: throw UsageException("name one report")
        if (options.flag("--targets")) return targets(terminal, adapter, options, terminal.workingDir.resolve(report))
        terminal.out.print(Summary.of(parse(adapter, terminal.workingDir.resolve(report))).format())
        return CheckResult.EXIT_CLEAN
    }

    private fun targets(
        terminal: Terminal,
        adapter: MutationAdapter,
        options: Options,
        report: Path
    ): Int {
        val since = options.value("--since")
        val root = options.value("--root")?.let { terminal.workingDir.resolve(it) } ?: Git.toplevel(terminal.workingDir)
        if (adapter.tool != "pit" || since == null || root == null) {
            throw UsageException(
                when {
                    adapter.tool != "pit" -> "--targets reads only reports of PIT (--tool pit)"
                    since == null -> "--targets needs --since <commit of the report>"
                    else -> "--targets runs in a Git repository, or with --root"
                }
            )
        }
        val list = { name: String ->
            options
                .value(name)
                ?.split(',')
                ?.filter { it.isNotBlank() }
                .orEmpty()
        }
        val selection = PitTargets.forProject(root, options.value("--project").orEmpty(), list("--ignore"))
        val parsed = if (Files.isRegularFile(report)) runCatching { adapter.parse(report) }.getOrNull() else null
        val changes = PitTargets.changes(root, since)
        when (val decision = selection.decide(parsed, changes, list("--include"), list("--exclude"))) {
            is PitTargets.Decision.All -> {
                terminal.err.println("code-slop: PIT runs over every class of the group, because ${decision.reason}.")
                terminal.out.println("all")
            }

            is PitTargets.Decision.Classes -> {
                terminal.out.println(decision.classes.joinToString(",").ifEmpty { "none" })
            }
        }
        return CheckResult.EXIT_CLEAN
    }

    private fun parse(
        adapter: MutationAdapter,
        path: Path
    ): MutationReport {
        val report =
            runCatching { adapter.parse(path) }.getOrElse {
                throw UsageException("$path is no report of ${adapter.tool} that can be read: $it", it)
            }
        if (report.mutants.isEmpty()) throw UsageException("$path has no mutants. Is it a report of ${adapter.tool}?")
        return report
    }
}
