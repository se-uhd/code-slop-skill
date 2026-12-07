package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The modes of `mutation --tool pit` that choose classes and tests, with those of [ReadsCommand]. `--targets` prints
 * the classes of a change that PIT mutates ([PitTargets]): a list for `-PpitTargets`, `none`, or `all` with the reason
 * on stderr, or the classes of a shard with `--shard` ([ShardSplit]). `--list-unmutated` prints the classes of the
 * group without a mutant in a report, and `--list-shard` the classes of a shard.
 */
object TargetsCommand {
    internal val OPTIONS =
        setOf(
            "--since",
            "--base",
            "--project",
            "--include",
            "--exclude",
            "--ignore",
            "--unmutated",
            "--shard",
            "--reads",
            "--tests-file",
            "--root"
        )

    /** The modes, which [PitAdapter] adds to `code-slop mutation`. */
    val modes: List<MutationMode> = listOf(Targets, Unmutated, Shards) + ReadsCommand.modes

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
        val reads = file(request, "--reads")?.let(TestReads::read)
        val selection = PitTargets.forProject(root, project(request), list(values, "--ignore"), reads)
        val report = request.report
        val parsed = if (Files.isRegularFile(report)) runCatching { PitAdapter().parse(report) }.getOrNull() else null
        val unmutated = file(request, "--unmutated")?.let(::names)
        val shard = shard(values)
        val split = ShardSplit(PitTargets.mainClasses(root, project(request)), parsed)
        val pick: (List<String>) -> List<String> = { chosen -> shard?.let { split.classesOf(chosen, it) } ?: chosen }
        val changes = PitTargets.changes(root, since)
        val decision =
            if (changes != null && !PitTargets.descends(root, since, base)) {
                PitTargets.Decision.All("the commit of the full run is no ancestor of $base")
            } else {
                selection.decide(parsed, changes, list(values, "--include"), list(values, "--exclude"), unmutated, pick)
            }
        val printed =
            when (decision) {
                is PitTargets.Decision.Classes -> decision.classes
                is PitTargets.Decision.All -> shard?.let { split.classesOf(group(request, root), it) }
            }
        if (decision is PitTargets.Decision.All) {
            request.err.println("code-slop: PIT runs over every class of the group, because ${decision.reason}.")
        }
        request.out.println(printed?.joinToString(",")?.ifEmpty { "none" } ?: "all")
        // ADR-020 the test classes for -PpitTests, and an empty file for every test
        values["--tests-file"]?.let { file ->
            val tests = (decision as? PitTargets.Decision.Classes)?.tests.orEmpty()
            Files.writeString(request.workingDir.resolve(file), tests.joinToString(","))
        }
    }

    private fun names(file: Path): Set<String> =
        Files
            .readAllLines(file)
            .map(String::trim)
            .filterNot(String::isEmpty)
            .toSet()

    private fun listShard(request: MutationMode.Request) {
        val root = root(request)
        val shard = shard(request.values) ?: Shard(1, 1)
        val report =
            request.report
                .takeIf { Files.isRegularFile(it) }
                ?.let { runCatching { PitAdapter().parse(it) }.getOrNull() }
        val classes =
            ShardSplit(PitTargets.mainClasses(root, project(request)), report).classesOf(group(request, root), shard)
        request.out.println(classes.joinToString(",").ifEmpty { "none" })
    }

    // ADR-011 a shard of 1 is the whole group, so the choice keeps its answer all
    private fun shard(values: Map<String, String>): Shard? =
        values["--shard"]
            ?.let {
                Shard.parse(it) ?: throw MutationModeException("--shard names <index>/<count>, such as 2/3, not $it")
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

    internal fun project(request: MutationMode.Request): String = request.values["--project"].orEmpty()

    private fun file(
        request: MutationMode.Request,
        option: String
    ): Path? = request.values[option]?.let { request.workingDir.resolve(it) }?.takeIf { Files.isRegularFile(it) }

    private fun listUnmutated(request: MutationMode.Request) {
        val root = root(request)
        val parsed =
            runCatching { PitAdapter().parse(request.report) }.getOrElse {
                throw MutationModeException("${request.report} is no report of pit that can be read: $it", it)
            }
        PitTargets
            .forProject(root, project(request))
            .unmutated(parsed, list(request.values, "--include"), list(request.values, "--exclude"))
            .forEach(request.out::println)
    }

    internal fun root(request: MutationMode.Request): Path =
        request.root("the modes of PIT run in a Git repository, or with --root")

    internal fun list(
        values: Map<String, String>,
        name: String
    ): List<String> =
        values[name]
            ?.split(',')
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
