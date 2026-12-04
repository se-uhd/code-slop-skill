package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.mutation.MutationModeException
import de.seuhd.codeslop.cli.util.Git
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.io.path.isRegularFile

/**
 * The runner of the shell sampler. It mutates shell scripts and jq modules ([SamplerOperators]) one mutation at a time,
 * in worktrees of HEAD in the directory of the report. It runs the test files of the mutated file ([SamplerTests]) with
 * [command]. The command runs in the worktree with the test files as its arguments and prints
 * TAP. Each test file must pass without a mutation first. A run that takes longer than [timeout], or three times the
 * runs without a mutation plus 30 seconds, stops. The runner writes `results.tsv` and `tests.tsv` for
 * [ShellSamplerAdapter], and the output of each run.
 */
class ShellSampler(
    private val root: Path,
    private val command: String,
    private val workers: Int,
    private val timeout: Duration?,
    private val log: PrintStream
) {
    private class Job(
        val file: SourceFile,
        val mutation: Mutation,
        val tests: List<String>
    )

    private class Baseline(
        val tests: List<String>,
        val duration: Duration
    )

    private class Execution(
        val output: String,
        val exit: Int?
    )

    /** Mutates [files], the paths of shell scripts and jq modules relative to the root, and writes [report]. */
    fun run(
        files: List<String>,
        report: Path
    ) {
        val output = report.toAbsolutePath().parent
        Files.createDirectories(output.resolve(TAP))
        val dir = output.resolve(WORKTREES)
        dir.toFile().deleteRecursively()
        Git.run(root, "worktree", "prune")
        val trees = mutableListOf<Path>()
        try {
            repeat(workers) { trees.add(worktree(dir.resolve("w$it"))) }
            val sources = sources(trees.first())
            val targets =
                files.map { path ->
                    sources.firstOrNull { it.path == path }
                        ?: throw MutationModeException("$path is no shell script or jq module that Git tracks at HEAD")
                }
            val selection = SamplerTests(sources) { path -> test(sources, path) }
            val jobs =
                targets.flatMap { file ->
                    val tests = selection.of(file.path)
                    SamplerOperators.of(file).map { Job(file, it, tests) }
                }
            val baseline = baseline(jobs.flatMap { it.tests }.distinct().sorted(), trees, output)
            val rows = jobs(jobs, trees, baseline, output)
            Files.writeString(report, rows.joinToString("") { "$it\n" })
            Files.writeString(
                report.resolveSibling("tests.tsv"),
                baseline.entries.joinToString("") { (file, run) -> run.tests.joinToString("") { "$file\t$it\n" } }
            )
        } finally {
            trees.forEach { Git.run(root, "worktree", "remove", "--force", it.toString()) }
            Git.run(root, "worktree", "prune")
            dir.toFile().deleteRecursively()
        }
    }

    private fun worktree(path: Path): Path =
        path.also {
            Git.run(root, "worktree", "add", "--detach", it.toString(), "HEAD")
                ?: throw MutationModeException("git worktree add failed in $root, so the tests cannot run")
        }

    private fun sources(tree: Path): List<SourceFile> =
        Git.paths(tree, "ls-files", "-z").orEmpty().mapNotNull { path ->
            val file = tree.resolve(path)
            val language = Languages.of(tree, path)?.takeIf { it.id in SamplerOperators.languages }
            if (language != null &&
                file.isRegularFile()
            ) {
                SourceFile(path, language, String(Files.readAllBytes(file)))
            } else {
                null
            }
        }

    private fun test(
        sources: List<SourceFile>,
        path: String
    ): Boolean =
        sources
            .first { it.path == path }
            .language.testPatterns
            .any { it.containsMatchIn(path) }

    private fun baseline(
        tests: List<String>,
        trees: List<Path>,
        output: Path
    ): Map<String, Baseline> {
        val runs =
            parallel(trees, tests) { tree, file, index ->
                val start = System.nanoTime()
                val execution = execute(tree, listOf(file), null, output.resolve(TAP).resolve("baseline-$index.tap"))
                val tap = Tap(execution.output)
                when {
                    tap.failures.isNotEmpty() -> {
                        throw MutationModeException(
                            "the tests of $file fail without a mutant, so a failure would not show a kill. Fix them " +
                                "first: ${tap.failures.joinToString()}"
                        )
                    }

                    execution.exit != 0 || tap.tests.isEmpty() -> {
                        throw MutationModeException(
                            "without a mutant, the test command exits with ${execution.exit} for $file or reports no " +
                                "test, so no run can show a kill"
                        )
                    }

                    else -> {
                        Baseline(tap.tests, Duration.ofNanos(System.nanoTime() - start))
                    }
                }
            }
        return tests.zip(runs).toMap()
    }

    private fun jobs(
        jobs: List<Job>,
        trees: List<Path>,
        baseline: Map<String, Baseline>,
        output: Path
    ): List<String> =
        parallel(trees, jobs) { tree, job, index ->
            val limit =
                timeout ?: job.tests
                    .map { baseline.getValue(it).duration }
                    .fold(Duration.ZERO, Duration::plus)
                    .multipliedBy(FACTOR)
                    .plus(SLACK)
            val target = tree.resolve(job.file.path)
            val mutated = job.mutation.apply(job.file.text)
            val status =
                if (job.tests.isEmpty()) {
                    Status("uncovered", emptyList())
                } else {
                    Files.writeString(target, mutated)
                    try {
                        status(execute(tree, job.tests, limit, output.resolve(TAP).resolve("$index.tap")))
                    } finally {
                        Files.writeString(target, job.file.text)
                    }
                }
            val line = job.file.lineOf(job.mutation.start)
            log.println("${index + 1}/${jobs.size} ${job.file.path}:$line ${job.mutation.operator} ${status.name}")
            listOf(
                job.file.path,
                line.toString(),
                job.mutation.operator,
                status.name,
                mutated.lines()[line - 1].replace('\t', ' ').trimStart(),
                status.tests.joinToString("|")
            ).joinToString("\t")
        }.sortedWith(compareBy({ it.substringBefore('\t') }, { it.split('\t')[1].toInt() }))

    private class Status(
        val name: String,
        val tests: List<String>
    )

    private fun status(execution: Execution): Status {
        val tap = Tap(execution.output)
        return when {
            execution.exit == null -> Status("timed-out", tap.failures)
            tap.failures.isNotEmpty() -> Status("killed", tap.failures)
            execution.exit == 0 && tap.tests.isNotEmpty() -> Status("survived", emptyList())
            else -> Status("invalid", emptyList())
        }
    }

    private fun execute(
        tree: Path,
        tests: List<String>,
        limit: Duration?,
        output: Path
    ): Execution {
        val process =
            ProcessBuilder(listOf("sh", "-c", $$"$$command \"$@\"", "sh") + tests)
                .directory(tree.toFile())
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start()
        val finished =
            if (limit ==
                null
            ) {
                process.waitFor() >= 0
            } else {
                process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)
            }
        if (!finished) {
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly().waitFor()
        }
        return Execution(String(Files.readAllBytes(output)), if (finished) process.exitValue() else null)
    }

    private fun <T, R> parallel(
        trees: List<Path>,
        items: List<T>,
        work: (Path, T, Int) -> R
    ): List<R> {
        val free = LinkedBlockingQueue(trees)
        val pool = Executors.newFixedThreadPool(trees.size)
        try {
            val futures =
                items.mapIndexed { index, item ->
                    pool.submit<R> {
                        val tree = free.take()
                        try {
                            work(tree, item, index)
                        } finally {
                            free.put(tree)
                        }
                    }
                }
            return futures.map { future ->
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        const val TAP = "tap"
        const val WORKTREES = "worktrees"
        const val FACTOR = 3L
        private val SLACK: Duration = Duration.ofSeconds(30)
    }
}
