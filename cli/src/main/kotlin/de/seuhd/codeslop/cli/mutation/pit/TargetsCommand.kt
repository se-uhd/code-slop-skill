package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The options `--targets` and `--list-unmutated` of `mutation --tool pit`. `--targets` prints the classes of a change
 * that PIT mutates ([PitTargets]): a list for `-PpitTargets`, `none`, or `all` with the reason on stderr.
 * `--list-unmutated` prints the classes of the group without a mutant in the report of a full run, one per line.
 */
object TargetsCommand {
    /** The options that take a value. */
    val OPTIONS = setOf("--since", "--base", "--project", "--include", "--exclude", "--ignore", "--unmutated", "--root")

    /** Prints the decision for the change since `--since` from [report], the full run of [adapter], and returns 0. */
    fun run(
        terminal: Terminal,
        adapter: MutationAdapter,
        options: Options,
        report: Path
    ): Int {
        val since = options.value("--since") ?: throw UsageException("--targets needs --since <commit of the report>")
        val root = root(terminal, adapter, options)
        val base = options.value("--base") ?: "HEAD"
        val selection = PitTargets.forProject(root, options.value("--project").orEmpty(), list(options, "--ignore"))
        val parsed = if (Files.isRegularFile(report)) runCatching { adapter.parse(report) }.getOrNull() else null
        val unmutated =
            options
                .value("--unmutated")
                ?.let { terminal.workingDir.resolve(it) }
                ?.takeIf { Files.isRegularFile(it) }
                ?.let { file ->
                    Files
                        .readAllLines(file)
                        .map(String::trim)
                        .filterNot(String::isEmpty)
                        .toSet()
                }
        val changes = PitTargets.changes(root, since)
        val decision =
            if (changes != null && !PitTargets.descends(root, since, base)) {
                PitTargets.Decision.All("the commit of the full run is no ancestor of $base")
            } else {
                selection.decide(parsed, changes, list(options, "--include"), list(options, "--exclude"), unmutated)
            }
        when (decision) {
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

    /** Prints the classes of the group without a mutant in [report], the report of a full run, and returns 0. */
    fun listUnmutated(
        terminal: Terminal,
        adapter: MutationAdapter,
        options: Options,
        report: Path
    ): Int {
        val root = root(terminal, adapter, options)
        val parsed =
            runCatching { adapter.parse(report) }.getOrElse {
                throw UsageException("$report is no report of ${adapter.tool} that can be read: $it", it)
            }
        PitTargets
            .forProject(root, options.value("--project").orEmpty())
            .unmutated(parsed, list(options, "--include"), list(options, "--exclude"))
            .forEach(terminal.out::println)
        return CheckResult.EXIT_CLEAN
    }

    private fun root(
        terminal: Terminal,
        adapter: MutationAdapter,
        options: Options
    ): Path {
        val root = options.value("--root")?.let { terminal.workingDir.resolve(it) } ?: Git.toplevel(terminal.workingDir)
        if (adapter !is PitAdapter) throw UsageException("--targets and --list-unmutated read only reports of PIT")
        return root ?: throw UsageException("--targets and --list-unmutated run in a Git repository, or with --root")
    }

    private fun list(
        options: Options,
        name: String
    ): List<String> =
        options
            .value(name)
            ?.split(',')
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
