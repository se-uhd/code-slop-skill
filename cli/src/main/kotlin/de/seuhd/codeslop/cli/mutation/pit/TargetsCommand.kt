package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * The modes `--targets` and `--list-unmutated` of `mutation --tool pit`. `--targets` prints the classes of a change
 * that PIT mutates ([PitTargets]): a list for `-PpitTargets`, `none`, or `all` with the reason on stderr.
 * `--list-unmutated` prints the classes of the group without a mutant in the report of a full run, one per line.
 */
object TargetsCommand {
    private val OPTIONS =
        setOf("--since", "--base", "--project", "--include", "--exclude", "--ignore", "--unmutated", "--root")

    /** The modes, which [PitAdapter] adds to `code-slop mutation`. */
    val modes: List<MutationMode> = listOf(Targets, Unmutated)

    private object Targets : MutationMode {
        override val flag = "--targets"
        override val options = OPTIONS

        override fun run(request: MutationMode.Request) = targets(request)
    }

    private object Unmutated : MutationMode {
        override val flag = "--list-unmutated"
        override val options = OPTIONS

        override fun run(request: MutationMode.Request) = listUnmutated(request)
    }

    private fun targets(request: MutationMode.Request) {
        val values = request.values
        val since = values["--since"] ?: throw MutationModeException("--targets needs --since <commit of the report>")
        val root = root(request)
        val base = values["--base"] ?: "HEAD"
        val selection = PitTargets.forProject(root, values["--project"].orEmpty(), list(values, "--ignore"))
        val report = request.report
        val parsed = if (Files.isRegularFile(report)) runCatching { PitAdapter().parse(report) }.getOrNull() else null
        val unmutated =
            values["--unmutated"]
                ?.let { request.workingDir.resolve(it) }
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
                selection.decide(parsed, changes, list(values, "--include"), list(values, "--exclude"), unmutated)
            }
        when (decision) {
            is PitTargets.Decision.All -> {
                request.err.println("code-slop: PIT runs over every class of the group, because ${decision.reason}.")
                request.out.println("all")
            }

            is PitTargets.Decision.Classes -> {
                request.out.println(decision.classes.joinToString(",").ifEmpty { "none" })
            }
        }
    }

    private fun listUnmutated(request: MutationMode.Request) {
        val root = root(request)
        val parsed =
            runCatching { PitAdapter().parse(request.report) }.getOrElse {
                throw MutationModeException("${request.report} is no report of pit that can be read: $it", it)
            }
        PitTargets
            .forProject(root, request.values["--project"].orEmpty())
            .unmutated(parsed, list(request.values, "--include"), list(request.values, "--exclude"))
            .forEach(request.out::println)
    }

    private fun root(request: MutationMode.Request): Path =
        request.values["--root"]?.let { request.workingDir.resolve(it) } ?: Git.toplevel(request.workingDir)
            ?: throw MutationModeException("--targets and --list-unmutated run in a Git repository, or with --root")

    private fun list(
        values: Map<String, String>,
        name: String
    ): List<String> =
        values[name]
            ?.split(',')
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
