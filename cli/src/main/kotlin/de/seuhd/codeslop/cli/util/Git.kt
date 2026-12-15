package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** Runs Git in a directory. Every method returns null when Git fails, such as outside a repository. */
object Git {
    private val TIMEOUT: Duration = Duration.ofSeconds(60)
    private const val IGNORE_FIELDS = 4
    private const val PATH = 3

    /**
     * Runs `git -C dir args` and returns its standard output without the final newline, or null when it fails or runs
     * longer than [timeout]. The output goes to a temporary file, so that the timeout holds while Git still writes.
     */
    fun run(
        dir: Path,
        vararg args: String,
        timeout: Duration = TIMEOUT
    ): String? = run(dir, args.toList(), timeout, input = null)

    private fun run(
        dir: Path,
        args: List<String>,
        timeout: Duration,
        input: String?
    ): String? = exec(dir, args, input, timeout = timeout)?.takeIf { it.code == 0 }?.text

    /** The exit code and the output [bytes] of a Git run, and the output [text] without the final line feeds. */
    class Output(
        val code: Int,
        val bytes: ByteArray
    ) {
        val text: String get() = String(bytes).trimEnd('\n')
    }

    /**
     * Runs `git -C dir args` with [input] on its standard input and the variables [env] added to its environment, and
     * returns its exit code and output, or null when Git cannot start or runs longer than [timeout].
     */
    fun exec(
        dir: Path,
        args: List<String>,
        input: String? = null,
        env: Map<String, String> = emptyMap(),
        timeout: Duration = TIMEOUT
    ): Output? {
        if (!Files.isDirectory(dir)) return null
        val output = Files.createTempFile("code-slop-git", ".out")
        return try {
            val process =
                runCatching {
                    ProcessBuilder(listOf("git", "-C", dir.toString()) + args)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .redirectOutput(output.toFile())
                        .also { it.environment().putAll(env) }
                        .start()
                }.getOrNull()
            runCatching { process?.outputStream?.use { stream -> input?.let { stream.write(it.toByteArray()) } } }
            val finished = process?.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS) == true
            if (!finished) process?.destroyForcibly()
            if (finished) Output(process.exitValue(), Files.readAllBytes(output)) else null
        } finally {
            Files.deleteIfExists(output)
        }
    }

    /** The root of the worktree that holds [dir]. */
    fun toplevel(dir: Path): Path? = run(dir, "rev-parse", "--show-toplevel")?.let { Path.of(it).toRealPath() }

    /** The common Git directory of the repository that holds [dir], the same for all of its worktrees. */
    fun commonDir(dir: Path): Path? =
        run(dir, "rev-parse", "--path-format=absolute", "--git-common-dir")?.let { Path.of(it).toRealPath() }

    /** Whether Git ignores [relative], a path relative to the worktree [root]. */
    fun ignored(
        root: Path,
        relative: String
    ): Boolean = run(root, "check-ignore", "-q", "--", relative) != null

    /** The paths in [relative], relative to the worktree [root], that Git ignores. One Git process checks them all. */
    fun ignored(
        root: Path,
        relative: Collection<String>
    ): Set<String> {
        if (relative.isEmpty()) return emptySet()
        val input = relative.joinToString("\u0000", postfix = "\u0000")
        val output = run(root, listOf("check-ignore", "--stdin", "-z"), TIMEOUT, input)
        return output
            ?.split('\u0000')
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
    }

    /**
     * For each path in [relative] that Git ignores, the rule that ignores it as `<file>:<line>: <pattern>`, such as
     * `.gitignore:2: .claude/`. Git never ignores a tracked file.
     */
    fun ignoreRules(
        root: Path,
        relative: Collection<String>
    ): Map<String, String> {
        if (relative.isEmpty()) return emptyMap()
        val input = relative.joinToString("\u0000", postfix = "\u0000")
        val fields = run(root, listOf("check-ignore", "--stdin", "-z", "-v"), TIMEOUT, input)?.split('\u0000').orEmpty()
        return fields
            .chunked(IGNORE_FIELDS)
            .filter { it.size == IGNORE_FIELDS && !it[2].startsWith("!") }
            .associate { fields -> fields[PATH] to "${fields[0]}:${fields[1]}: ${fields[2]}" }
    }

    /**
     * The paths that `git -C dir args` prints, where [args] include `-z`. Without `-z`, Git puts a path with a
     * non-ASCII character, a quote, a backslash, or a control character in C quotes, which no caller can match.
     */
    fun paths(
        dir: Path,
        vararg args: String
    ): List<String>? = run(dir, *args)?.split('\u0000')?.filter { it.isNotEmpty() }

    /** The HEAD commit of each worktree of the repository that holds [dir], by the real path of the worktree root. */
    fun worktreeHeads(dir: Path): Map<String, String> {
        val heads = mutableMapOf<String, String>()
        var worktree: String? = null
        for (line in paths(dir, "worktree", "list", "--porcelain", "-z").orEmpty()) {
            when {
                line.startsWith("worktree ") -> {
                    worktree =
                        runCatching { Path.of(line.removePrefix("worktree ")).toRealPath().toString() }.getOrNull()
                }

                line.startsWith("HEAD ") && worktree != null -> {
                    heads[worktree] = line.removePrefix("HEAD ")
                }
            }
        }
        return heads
    }

    /**
     * The files that the commit [revision] adds or changes, or with [filter] `D` deletes, as paths relative to the
     * worktree [root].
     */
    fun commitFiles(
        root: Path,
        revision: String,
        filter: String = "d"
    ): List<String> =
        paths(
            root,
            "diff-tree",
            "-z",
            "--no-commit-id",
            "--name-only",
            "-r",
            "--root",
            "--diff-filter=$filter",
            revision
        ).orEmpty()
}
