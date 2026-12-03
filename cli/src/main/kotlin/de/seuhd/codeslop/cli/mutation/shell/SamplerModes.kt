package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationMode
import de.seuhd.codeslop.cli.mutation.MutationModeException
import de.seuhd.codeslop.cli.mutation.Summary
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path
import java.time.Duration

/**
 * The modes `--run` and `--targets` of `mutation --tool shell-sampler`. `--run` runs the sampler ([ShellSampler]) over
 * the files of `--files` or the scripts that changed since `--since`, writes the report, and prints its summary.
 * `--targets` prints the scripts that changed since `--since`: the shell scripts and jq modules outside the tests that
 * Git lists as changed or new, separated by commas, or `none`.
 */
object SamplerModes {
    /** The modes, which [ShellSamplerAdapter] adds to `code-slop mutation`. */
    val modes: List<MutationMode> = listOf(Run, Targets)

    private object Run : MutationMode {
        override val flag = "--run"
        override val options = setOf("--tests", "--workers", "--files", "--since", "--timeout", "--root")

        override fun run(request: MutationMode.Request) {
            val values = request.values
            val root = root(request)
            val command = values["--tests"] ?: throw MutationModeException("--run needs --tests <command>")
            val workers = number(values, "--workers") ?: 1
            val timeout = number(values, "--timeout")?.let { Duration.ofSeconds(it.toLong()) }
            val files =
                values["--files"]?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
                    ?: values["--since"]?.let { targets(root, it) }
                    ?: throw MutationModeException("--run needs --files <path>,... or --since <commit>")
            if (files.isEmpty()) {
                request.err.println("code-slop: no shell script or jq module changed, so the sampler mutates nothing.")
                return
            }
            ShellSampler(root, command, workers, timeout, request.err).run(files, request.report)
            request.out.print(Summary.of(ShellSamplerAdapter().parse(request.report)).format())
        }
    }

    private object Targets : MutationMode {
        override val flag = "--targets"
        override val options = setOf("--since", "--root")

        override fun run(request: MutationMode.Request) {
            val since = request.values["--since"] ?: throw MutationModeException("--targets needs --since <commit>")
            request.out.println(targets(root(request), since).joinToString(",").ifEmpty { "none" })
        }
    }

    private fun targets(
        root: Path,
        since: String
    ): List<String> {
        val changed =
            Git.paths(root, "diff", "--name-only", "--no-renames", "--diff-filter=d", "-z", since, "--")
                ?: throw MutationModeException("$since is no commit of the repository at $root")
        val untracked = Git.paths(root, "ls-files", "-z", "--others", "--exclude-standard").orEmpty()
        return (changed + untracked).distinct().sorted().filter { path ->
            val language = Languages.of(root, path)
            language != null && language.id in SamplerOperators.languages &&
                language.testPatterns.none { it.containsMatchIn(path) }
        }
    }

    private fun number(
        values: Map<String, String>,
        name: String
    ): Int? =
        values[name]?.let { value ->
            value.toIntOrNull()?.takeIf { it > 0 } ?: throw MutationModeException("$name is a number above 0")
        }

    private fun root(request: MutationMode.Request): Path =
        request.root("the shell sampler runs in a Git repository, or with --root")
}
