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
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.glossary.GlossaryCheck
import de.seuhd.codeslop.cli.glossary.GlossaryCommand
import de.seuhd.codeslop.cli.hook.CheckTextCommand
import de.seuhd.codeslop.cli.hook.Dispatcher
import de.seuhd.codeslop.cli.hook.HookEvent
import de.seuhd.codeslop.cli.hook.HookOutput
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import de.seuhd.codeslop.cli.review.ReviewCommands
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.PathArguments
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.vendor.Vendor
import de.seuhd.codeslop.cli.writing.CatalogInstructions
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.TropesCommand
import de.seuhd.codeslop.cli.writing.WritingReport
import de.seuhd.codeslop.cli.writing.WritingRulesSync
import java.io.IOException
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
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
    fun root(options: Options): Path =
        (options.value("--root")?.let { workingDir.resolve(it).normalize() } ?: Git.toplevel(workingDir) ?: workingDir)
            .toRealPath()

    /** The configuration in the file that `--config` names relative to [root], or else the one in [root]. */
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
 * The code-slop command line. Each subcommand returns one of the exit codes in [CheckResult]. When `hook` cannot handle
 * an event, it prints one line and returns 1, which no agent reads as a block.
 */
class Cli(
    private val terminal: Terminal
) {
    fun run(args: List<String>): Int {
        val command = args.firstOrNull()
        val rest = args.drop(1)
        val usage = USAGES.firstOrNull { it.name == command }
        return try {
            when {
                command == Options.HELP -> help(usageOfAll())
                usage != null && Options.help(rest) -> help(usage.page())
                else -> dispatch(command, rest)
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
        } catch (e: ConfigException) {
            terminal.err.println("code-slop $command: ${e.message}")
            CheckResult.EXIT_FAILURE
        } catch (e: IOException) {
            terminal.err.println("code-slop $command: ${describe(e)}")
            CheckResult.EXIT_FAILURE
        }
    }

    private fun dispatch(
        command: String?,
        rest: List<String>
    ): Int =
        when (command) {
            "--version", "version" -> {
                CheckResult.EXIT_CLEAN.also {
                    terminal.out.println(
                        "code-slop ${BuildVersion.CURRENT}"
                    )
                }
            }

            "hook" -> {
                hook(rest)
            }

            in Commands.ALL -> {
                Commands.ALL.getValue(command.orEmpty())(terminal, rest)
            }

            else -> {
                Checks.byName(command.orEmpty())?.let { Commands.check(terminal, it.name, rest) } ?: usage()
            }
        }

    private fun describe(e: IOException): String =
        when (e) {
            is NoSuchFileException -> "${e.file}: no such file or directory"
            is FileSystemException -> "${e.file}: ${e.reason ?: e.javaClass.simpleName}"
            else -> e.message ?: e.javaClass.simpleName
        }

    private fun hook(args: List<String>): Int {
        val options = Options.parse(args, valued = setOf("--root"), known = setOf("--session", GUARD))
        val project = options.value("--root")?.let { terminal.workingDir.resolve(it).normalize() }
        val text = terminal.input.readBytes().toString(Charsets.UTF_8)
        val event = HookEvent.parse(text, terminal.workingDir) ?: return CheckResult.EXIT_CLEAN
        val dispatcher = Dispatcher(project, session = options.flag("--session"))
        val output =
            runCatching { dispatcher.handle(event) }.getOrElse { e ->
                if (e is Toml.TomlException) throw e
                HookOutput(CheckResult.EXIT_FAILURE, stderr = "code-slop hook: ${e.javaClass.simpleName}: ${e.message}")
            }
        if (output.stdout.isNotEmpty()) terminal.out.println(output.stdout)
        if (output.stderr.isNotEmpty()) terminal.err.println(output.stderr)
        return output.exitCode
    }

    private fun help(text: String): Int {
        terminal.out.println(text)
        return CheckResult.EXIT_CLEAN
    }

    private fun usage(): Int {
        terminal.err.println(usageOfAll())
        return CheckResult.EXIT_FAILURE
    }

    companion object {
        private const val SUMMARY_COLUMN = 58

        // ADR-016 the push guard checks every shell command and edit tool, also without the option, so that a launcher
        // of an earlier release keeps the guard. A CLI without the guard refuses the option, so that the launcher that
        // passes it asks the user about the command
        private const val GUARD = "--guard"

        private val OPTIONS =
            """
            Options for the checks, scan-tests, vendor, writing, glossary, and check-text:
              --root <dir>     the repository root (default: the top level of the worktree that contains the
                               working directory)
              --config <file>  the configuration file (default: whichever of code-slop.toml, .code-slop.toml,
                               config/code-slop.toml, and .claude/code-slop/code-slop.toml exists in the root)
            """.trimIndent()

        private val USAGES =
            listOf(
                Usage("check-commit", "[--range <range> | --message-file <file>]", "check commit messages"),
                Usage("check-markdown", "[--fix] [--only rule-index] [<path>...]", "check Markdown files"),
                Usage("check-comments", "[--drafts] [<path>...]", "check the comments in code files"),
                Usage("check-messages", "[<path>...]", "check the messages that code prints or logs"),
                Usage(
                    "scan-tests",
                    "[<path>...]\n[--candidates] [--create-baseline | --update-baseline | --check-baseline-against " +
                        "<rev>]\n[--update-follows] [--list] [--list-data]",
                    "scan test files against the test catalog"
                ),
                Usage(
                    "hook",
                    "[--root <dir>] [--session | $GUARD]",
                    "dispatch a hook event from stdin, also to the push guard, with or without $GUARD",
                    options = false
                ),
                Usage("check-text", "--kind <kind> [<file>...]", "check a post, brief, report, or reply"),
                Usage("vendor", "[--check | --force]", "copy the skills and launchers into a repository"),
                Usage(
                    "review-record",
                    "--report <path> --base <commit> --head <commit|worktree>\n--kind full|short|verify " +
                        "--run <run id> [--previous <record>]\n| --plan --base <commit> --head <commit|worktree>\n" +
                        "| --accepted <record> <finding> <reason> [--maintainer]\n" +
                        "| --fixed <record> <finding> <commit>",
                    "record a review, print the plan of one, or mark a finding as accepted or fixed"
                ),
                Usage(
                    "check-review",
                    "--pre-push <remote> <url> | <base>..<head>",
                    "check that review records cover a push"
                ),
                Usage(
                    "mutation",
                    "--tool <tool> <report>\n[--targets --since <rev> [--base <rev>] [--unmutated <file>] " +
                        "[--project <dir>] [--shard <index>/<count>]\n" +
                        "  [--include | --exclude | --ignore <glob>,...]]\n" +
                        "[--list-unmutated [--project <dir>] [--include | --exclude <glob>,...]]\n" +
                        "[--list-shard --shard <index>/<count> [--project <dir>]\n" +
                        "  [--include | --exclude <glob>,...]]\n" +
                        "[--run --tests <command> (--files <path>,... | --since <rev>) [--workers <n>] " +
                        "[--timeout <seconds>]]",
                    "summarize a mutation report, list what to mutate, or run the shell sampler",
                    options = false
                ),
                Usage(
                    "catalog",
                    "(--check | --write-docs) [--root <dir>]",
                    "check the catalogs and profiles in a code-slop checkout, or write docs/catalog",
                    options = false
                ),
                Usage(
                    "writing",
                    "[--kinds <kinds>] [--range <range>] [<path>...]\n[--max-count <n>] [--candidates] [--as <kind>]",
                    "list the findings of the writing rules in a repository"
                ),
                Usage(
                    "glossary",
                    "[--check] [--glossary <file>] [--exclude <globs>]\n[--min-uses <n>]",
                    "list the terms for a glossary, or check a repository against its glossary"
                ),
                Usage(
                    "tropes",
                    "[--file <file>...]",
                    "print the trope catalog from tropes.fyi or from local files",
                    options = false
                ),
                Usage(
                    "writing-rules",
                    "[--check] --source <dir> [--root <dir>]",
                    "copy the writing rules from ai-slop, or check the copies",
                    options = false
                )
            )

        private fun usageOfAll(): String =
            buildList {
                addAll(listOf("Usage: code-slop <command> [options]", "", "Commands:"))
                addAll(USAGES.flatMap { it.lines() })
                addAll(
                    listOf(
                        "  --version".padEnd(SUMMARY_COLUMN) + " print the version",
                        "  --help".padEnd(SUMMARY_COLUMN) + " print this usage, or the usage of the command before it",
                        "",
                        OPTIONS
                    )
                )
            }.joinToString("\n")
    }

    private class Usage(
        val name: String,
        private val synopsis: String,
        private val summary: String,
        private val options: Boolean = true
    ) {
        fun lines(): List<String> {
            val lines = synopsis.lines()
            val first = "  $name ${lines.first()}".padEnd(SUMMARY_COLUMN) + " $summary"
            return listOf(first) + lines.drop(1).map { "    $it" }
        }

        fun page(): String {
            val lines = synopsis.lines()
            val usage = listOf("Usage: code-slop $name ${lines.first()}") + lines.drop(1).map { "    $it" }
            val about = listOf("", summary.replaceFirstChar(Char::uppercaseChar) + ".")
            return buildList {
                addAll(usage)
                addAll(about)
                addAll(listOfNotNull(OPTIONS.takeIf { options }?.let { "\n$it" }))
            }.joinToString("\n")
        }
    }
}

private object Commands {
    /** The subcommands besides `hook` and the checks, by name. */
    val ALL: Map<String, (Terminal, List<String>) -> Int> =
        mapOf(
            "scan-tests" to ::scanTests,
            "vendor" to ::vendor,
            "mutation" to ::mutation,
            "catalog" to ::catalog,
            "writing-rules" to ::writingRules,
            "writing" to ::writing,
            "glossary" to ::glossary,
            "tropes" to { terminal, args -> TropesCommand().run(terminal, args) },
            "check-text" to CheckTextCommand::run,
            "review-record" to { terminal, args -> ReviewCommands.record(terminal, args) },
            "check-review" to { terminal, args -> ReviewCommands.check(terminal, args) }
        )

    fun check(
        terminal: Terminal,
        name: String,
        args: List<String>
    ): Int {
        val options =
            Options.parse(
                args,
                valued = setOf("--root", "--config", "--range", "--message-file", "--only"),
                known = setOf("--fix", "--drafts")
            )
        val root = terminal.root(options)
        val missing = options.positional.filterNot { Files.exists(root.resolve(it)) }
        if (missing.isNotEmpty()) {
            return terminal.report(CheckResult(failures = missing.map { "$it: cannot read the file" }))
        }
        val range = options.value("--range")
        val messageFile = options.value("--message-file")
        val files = if (range == null && messageFile == null) PathArguments.files(root, options.positional) else null
        val target =
            when {
                range != null -> CheckTarget.Commits(range)
                messageFile != null -> CheckTarget.MessageFile(terminal.workingDir.resolve(messageFile))
                else -> CheckTarget.Files(files.orEmpty().map { Path.of(it) })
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
        return if (files?.isEmpty() == true) {
            CheckResult.EXIT_CLEAN
        } else {
            terminal.report(Checks.byName(name)!!.check(request))
        }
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
                    setOf(
                        "--candidates",
                        "--create-baseline",
                        "--update-baseline",
                        "--update-follows",
                        "--list",
                        "--list-data"
                    )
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
            Vendor(
                root,
                terminal.config(options, root),
                version = BuildVersion.CURRENT,
                force = options.flag("--force")
            )
        return terminal.report(if (options.flag("--check")) vendor.check() else vendor.write())
    }

    fun catalog(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root"), known = setOf("--check", "--write-docs"))
        val root = terminal.root(options)
        val resources = Resources.repository(root)
        val config = terminal.config(options, root)
        val check =
            CatalogCheck(
                resources,
                Detectors.all,
                MutationAdapters.all,
                Languages.all,
                Implementations(root),
                AvoidedWords.from(config),
                instructions = CatalogInstructions(config, root),
                repositories = config.strings("catalog.repositories").orEmpty()
            )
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

    fun writing(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options =
            Options.parse(
                args,
                valued = setOf("--root", "--config", "--kinds", "--range", "--max-count", "--as"),
                known = setOf("--candidates")
            )
        val root = terminal.root(options)
        val kinds =
            options
                .value("--kinds")
                ?.split(',')
                ?.map { kind("--kinds", it.trim()) }
                ?.toSet() ?: TextKind.entries.toSet()
        val report = WritingReport(root, terminal.config(options, root))
        val paths =
            PathArguments.files(
                root,
                options.positional.map { path ->
                    val absolute = terminal.workingDir.resolve(path).normalize()
                    root.relativize(absolute).invariantSeparatorsPathString
                }
            )
        val maxCount =
            options.value("--max-count")?.let {
                it.toIntOrNull()
                    ?: throw UsageException("--max-count takes a number")
            }
        val kind = options.value("--as")?.let { kind("--as", it) }
        val findings =
            if (kind == null) {
                report.findings(kinds, paths, options.value("--range"), maxCount, options.flag("--candidates"))
            } else {
                report.texts(kind, paths.orEmpty(), options.flag("--candidates"))
            }
        report.exclusions.forEach { terminal.err.println("code-slop writing: skips ${it.path}: ${it.reason}") }
        findings.forEach {
            terminal.out.println(if (report.candidate(it)) "$it [candidate]" else it.toString())
        }
        return CheckResult.EXIT_CLEAN
    }

    private fun kind(
        option: String,
        key: String
    ): TextKind = TextKind.of(key) ?: throw UsageException("$option names $key, which is not a kind of text")

    fun glossary(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options =
            Options.parse(
                args,
                valued = setOf("--root", "--config", "--glossary", "--exclude", "--min-uses"),
                known = setOf("--check")
            )
        val root = terminal.root(options)
        val minUses =
            options.value("--min-uses")?.let { it.toIntOrNull() ?: throw UsageException("--min-uses takes a number") }
                ?: GlossaryCheck.DEFAULT_MIN_USES
        val exclude =
            options
                .value("--exclude")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        val command = GlossaryCommand(root, terminal.config(options, root))
        command.skipped(options.value("--glossary")).forEach { terminal.err.println("code-slop glossary: $it") }
        return terminal.report(command.run(options.flag("--check"), options.value("--glossary"), exclude, minUses))
    }

    fun writingRules(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf("--root", "--source"), known = setOf("--check"))
        val root = terminal.root(options)
        val source =
            options.value("--source")?.let { terminal.workingDir.resolve(it).normalize() }
                ?: throw UsageException("--source must name a directory that holds ai-slop at the pinned commit")
        val sync = WritingRulesSync(root, source)
        return terminal.report(if (options.flag("--check")) sync.check() else sync.write())
    }

    fun mutation(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val modes = MutationAdapters.all.flatMap { it.modes }
        val options = Options.parse(args, valued = setOf("--tool") + modes.flatMap { it.options })
        val tools = MutationAdapters.all.joinToString(", ") { it.tool }
        val adapter =
            options.value("--tool")?.let { MutationAdapters.byTool(it) }
                ?: throw UsageException("--tool must be one of $tools")
        val report =
            terminal.workingDir.resolve(options.positional.singleOrNull() ?: throw UsageException("name one report"))
        val flag = modes.map { it.flag }.firstOrNull(options::flag)
        if (flag != null) return mode(terminal, adapter, flag, options, report)
        terminal.out.print(Summary.of(parse(adapter, report)).format())
        return CheckResult.EXIT_CLEAN
    }

    private fun mode(
        terminal: Terminal,
        adapter: MutationAdapter,
        flag: String,
        options: Options,
        report: Path
    ): Int {
        val mode =
            adapter.modes.firstOrNull { it.flag == flag } ?: throw UsageException(
                "$flag reads only reports of " +
                    MutationAdapters.all.filter { a -> a.modes.any { it.flag == flag } }.joinToString { it.tool }
            )
        val values = mode.options.mapNotNull { name -> options.value(name)?.let { name to it } }.toMap()
        try {
            mode.run(MutationMode.Request(report, values, terminal.workingDir, terminal.out, terminal.err))
        } catch (e: MutationModeException) {
            throw UsageException(e.message.orEmpty(), e)
        }
        return CheckResult.EXIT_CLEAN
    }

    private fun parse(
        adapter: MutationAdapter,
        path: Path
    ): MutationReport {
        val report =
            runCatching { adapter.parse(path) }.getOrElse {
                throw UsageException("cannot read $path as a report of ${adapter.tool}: $it", it)
            }
        if (report.mutants.isEmpty()) throw UsageException("$path has no mutants. Is it a report of ${adapter.tool}?")
        return report
    }
}
