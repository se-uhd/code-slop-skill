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
 * The option `--targets` of `mutation --tool pit`, which prints the classes of a change that PIT mutates
 * ([PitTargets]): a list for `-PpitTargets`, `none`, or `all` with the reason on stderr.
 */
object TargetsCommand {
    /** The options that take a value. */
    val OPTIONS = setOf("--since", "--project", "--include", "--exclude", "--ignore", "--root")

    /** Prints the decision for the change since `--since` from [report], the full run of [adapter], and returns 0. */
    fun run(
        terminal: Terminal,
        adapter: MutationAdapter,
        options: Options,
        report: Path
    ): Int {
        val since = options.value("--since")
        val root = options.value("--root")?.let { terminal.workingDir.resolve(it) } ?: Git.toplevel(terminal.workingDir)
        if (adapter !is PitAdapter || since == null || root == null) {
            throw UsageException(
                when {
                    adapter !is PitAdapter -> "--targets reads only reports of PIT (--tool pit)"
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
}
