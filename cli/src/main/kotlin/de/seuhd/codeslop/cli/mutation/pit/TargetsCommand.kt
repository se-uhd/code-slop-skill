package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The modes `--targets`, `--list-unmutated`, and `--list-shard` of `mutation --tool pit`. `--targets` prints the
 * classes that PIT mutates after a change ([PitTargets]): a list for `-PpitTargets`, `none`, or `all` with the reason
 * on stderr. With `--shard <index>/<count>`, it prints only the classes in that shard ([ShardSplit]).
 * `--list-unmutated` prints the classes of the group that have no mutant in the report of a full run, and
 * `--list-shard` prints the classes of a shard.
 */
object TargetsCommand {
    private val OPTIONS =
        setOf(
            "--since",
            "--base",
            "--project",
            "--include",
            "--exclude",
            "--ignore",
            "--unmutated",
            "--shard",
            "--root"
        )

    /** The modes, which [PitAdapter] adds to `code-slop mutation`. */
    val modes: List<MutationMode> = listOf(Targets, Unmutated, Shards)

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

    private object Shards : MutationMode {
        override val flag = "--list-shard"
        override val options = OPTIONS

        override fun run(request: MutationMode.Request) = listShard(request)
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
                PitTargets.Decision.All("the commit of the full run is not an ancestor of $base")
            } else {
                selection.decide(parsed, changes, list(values, "--include"), list(values, "--exclude"), unmutated)
            }
        if (decision is PitTargets.Decision.All) {
            request.err.println("code-slop: PIT runs over every class of the group, because ${decision.reason}.")
        }
        val shard = shard(values)
        val printed =
            when {
                shard != null -> {
                    val chosen = (decision as? PitTargets.Decision.Classes)?.classes ?: group(request, root)
                    ShardSplit(PitTargets.mainClasses(root, project(request)), parsed).classesOf(chosen, shard)
                }

                decision is PitTargets.Decision.Classes -> {
                    decision.classes
                }

                else -> {
                    null
                }
            }
        request.out.println(printed?.joinToString(",")?.ifEmpty { "none" } ?: "all")
    }

    private fun listShard(request: MutationMode.Request) {
        val root = root(request)
        val shard = shard(request.values) ?: Shard(1, 1)
        val report =
            request.report
                .takeIf {
                    Files.isRegularFile(it)
                }?.let { runCatching { PitAdapter().parse(it) }.getOrNull() }
        val classes =
            ShardSplit(
                PitTargets.mainClasses(root, project(request)),
                report
            ).classesOf(group(request, root), shard)
        request.out.println(classes.joinToString(",").ifEmpty { "none" })
    }

    // ADR-011 one shard is the whole group, so with --shard 1/1 the answer all stays all instead of a list of classes
    private fun shard(values: Map<String, String>): Shard? =
        values["--shard"]
            ?.let {
                Shard.parse(it) ?: throw MutationModeException("--shard takes <index>/<count>, such as 2/3, not $it")
            }?.takeIf { it.count > 1 }

    private fun group(
        request: MutationMode.Request,
        root: Path
    ): List<String> {
        val main = PitTargets.mainClasses(root, project(request))
        val include = list(request.values, "--include")
        val exclude = list(request.values, "--exclude")
        return main.topLevels
            .flatMap(main::within)
            .map { it.name }
            .filter { allowed(it, include, exclude) }
            .sorted()
    }

    private fun project(request: MutationMode.Request): String = request.values["--project"].orEmpty()

    private fun listUnmutated(request: MutationMode.Request) {
        val root = root(request)
        val parsed =
            runCatching { PitAdapter().parse(request.report) }.getOrElse {
                throw MutationModeException("cannot read ${request.report} as a report of pit: $it", it)
            }
        PitTargets
            .forProject(root, request.values["--project"].orEmpty())
            .unmutated(parsed, list(request.values, "--include"), list(request.values, "--exclude"))
            .forEach(request.out::println)
    }

    private fun root(request: MutationMode.Request): Path =
        request.root("the PIT modes need a Git repository or --root")

    private fun list(
        values: Map<String, String>,
        name: String
    ): List<String> =
        values[name]
            ?.split(',')
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
