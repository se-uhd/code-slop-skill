package de.seuhd.codeslop.cli

import de.seuhd.codeslop.cli.Terminal.Companion.REPOSITORY
import de.seuhd.codeslop.cli.catalog.ToolSuggestions
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.hook.CommitScan
import de.seuhd.codeslop.cli.hook.HookCommands
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import de.seuhd.codeslop.cli.review.ReviewCommands
import de.seuhd.codeslop.cli.tests.BaselineCommands
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.PathArguments
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

internal object Commands {
    val ALL: List<Command>
        get() =
            listOf(checks, tests, HookCommands.COMMANDS, installs, ReviewCommands.COMMANDS, mutation).flatten()

    private val checks =
        listOf(
            Command("check-markdown", "[<path>...]", "check the changelog and the architecture decision records") {
                terminal,
                args
                ->
                files(terminal, Checks.markdown, args)
            },
            Command("check-comments", "[<path>...]", "check the comments in code files against [comments] rules") {
                terminal,
                args
                ->
                files(terminal, Checks.comments, args)
            }
        )

    private val tests =
        listOf(
            Command(
                "scan-tests",
                "[--warnings | --list] [<path>...]",
                "scan test files against the test rule set and print the warnings too with --warnings, or list the " +
                    "files that the scan reads with --list"
            ) { terminal, args ->
                scanner(terminal, args, ::ScanTestsCommand, setOf(WARNINGS, LIST)) { command, options ->
                    when {
                        !options.flag(LIST) -> command.scan(options.positional, options.flag(WARNINGS))
                        options.flag(WARNINGS) -> throw UsageException("$LIST scans nothing, so it takes no $WARNINGS")
                        else -> command.list(options.positional)
                    }
                }
            },
            Command(
                "scan-commit-tests",
                "<commit>",
                "scan the test files of a commit and compare them and the baseline with its first parent"
            ) { terminal, args ->
                val options = Options.parse(args, valued = REPOSITORY)
                val commit = options.positional.singleOrNull() ?: throw UsageException("name one commit")
                terminal.report(CommitScan(terminal.root(options)).check(commit))
            },
            Command(
                "update-baseline",
                "",
                "write the baseline of the errors of the test scan, or lower the counts of an existing one"
            ) { terminal, args ->
                scanner(terminal, args, ::BaselineCommands, noArguments = "update-baseline") { command, _ ->
                    command.updateBaseline()
                }
            },
            Command(
                "check-baseline",
                "<rev>",
                "check that the baseline and the configuration file loosen no check of the revision"
            ) { terminal, args ->
                scanner(terminal, args, ::BaselineCommands) { command, options ->
                    val revision = options.positional.singleOrNull() ?: throw UsageException("name one revision")
                    command.checkBaseline(revision)
                }
            }
        )

    private val installs =
        listOf(
            Command(
                "install-vendored-copy",
                "[--force]",
                "copy the plugin and its skills into a repository without the plugin, and overwrite or delete a file " +
                    "with content that HEAD does not hold only with --force"
            ) { terminal, args ->
                install(terminal, args, "install-vendored-copy", setOf(FORCE)) { copy, options ->
                    copy.write(options.flag(FORCE))
                }
            },
            Command("check-vendored-copy", "", "check the vendored copy of a repository against this version") {
                terminal,
                args
                ->
                install(terminal, args, "check-vendored-copy") { copy, _ -> copy.check() }
            },
            Command(
                "suggest-tools",
                "",
                "name the tools of the profiles that apply and that the repository neither runs nor declines"
            ) { terminal, args ->
                val options = Options.parse(args, valued = REPOSITORY).withoutArguments("suggest-tools")
                val root = terminal.root(options)
                terminal.report(ToolSuggestions(root, terminal.config(options, root)).check())
            }
        )

    private val mutation =
        listOf(
            Command(
                "summarize-mutants",
                "--tool <tool> <report>",
                "summarize a report of a mutation testing tool",
                options = false
            ) { terminal, args -> summarize(terminal, args) }
        )

    private fun files(
        terminal: Terminal,
        check: Check,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = REPOSITORY)
        val root = terminal.root(options)
        val missing = options.positional.filterNot { Files.exists(root.resolve(it)) }
        if (missing.isNotEmpty()) {
            return terminal.report(
                CheckResult(failures = missing.map { row("missing-file", "cannot read the file", it) })
            )
        }
        val files = PathArguments.files(root, options.positional)
        val target = CheckTarget.Files(files.orEmpty().map(Path::of))
        val request = CheckRequest(root, terminal.config(options, root), target)
        return if (files?.isEmpty() == true) {
            CheckResult.EXIT_CLEAN
        } else {
            val result = check.check(request)
            val given = if (result.failures.isEmpty()) options.positional else emptyList()
            terminal.report(result + CheckResult(notes = given.mapNotNull { excluded(request, check, it) }))
        }
    }

    private fun excluded(
        request: CheckRequest,
        check: Check,
        path: String
    ): String? {
        val table = check.name.removePrefix("check-")
        val globs = request.config.strings("$table.exclude")?.map(::Glob) ?: return null
        val files = PathArguments.files(request.root, listOf(path)).orEmpty()
        val relative = files.map { RepositoryPaths.relative(request.root, Path.of(it)) }
        val message = "${check.name} did not read this path, because [$table] exclude leaves it out."
        return row("excluded-path", message, path)
            .takeIf { relative.isNotEmpty() && relative.all { file -> globs.any { it.matches(file) } } }
    }

    private fun <T> scanner(
        terminal: Terminal,
        args: List<String>,
        create: (Path, Config, PrintStream, PrintStream) -> T,
        flags: Set<String> = emptySet(),
        noArguments: String? = null,
        action: (T, Options) -> Int
    ): Int {
        val options = Options.parse(args, valued = REPOSITORY, known = flags)
        noArguments?.let(options::withoutArguments)
        val root = terminal.root(options)
        return action(create(root, terminal.config(options, root), terminal.out, terminal.err), options)
    }

    private fun install(
        terminal: Terminal,
        args: List<String>,
        command: String,
        flags: Set<String> = emptySet(),
        action: (VendoredCopy, Options) -> CheckResult
    ): Int {
        val options = Options.parse(args, valued = REPOSITORY, known = flags).withoutArguments(command)
        val root = terminal.root(options)
        val copy = VendoredCopy(root, terminal.config(options, root), version = BuildVersion.CURRENT)
        return terminal.report(action(copy, options))
    }

    private fun summarize(
        terminal: Terminal,
        args: List<String>
    ): Int {
        val options = Options.parse(args, valued = setOf(TOOL))
        val tools = MutationAdapters.all.joinToString(", ") { it.tool }
        val adapter =
            options.value(TOOL)?.let { MutationAdapters.byTool(it) }
                ?: throw UsageException("$TOOL must be one of $tools")
        val path =
            terminal.workingDir.resolve(options.positional.singleOrNull() ?: throw UsageException("name one report"))
        terminal.out.print(Summary.of(report(adapter, path)).format())
        return CheckResult.EXIT_CLEAN
    }

    private fun report(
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

    private const val WARNINGS = "--warnings"
    private const val LIST = "--list"
    private const val FORCE = "--force"
    private const val TOOL = "--tool"
}
