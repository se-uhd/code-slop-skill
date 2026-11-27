package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs Git in a directory. Every method returns null when Git fails, such as outside a repository. */
object Git {
    private const val TIMEOUT_SECONDS = 60L

    /** Runs `git -C dir args` and returns its standard output without the final newline, or null when it fails. */
    fun run(
        dir: Path,
        vararg args: String
    ): String? {
        val process =
            runCatching {
                ProcessBuilder(listOf("git", "-C", dir.toString()) + args)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.getOrNull()
        if (process == null || !Files.isDirectory(dir)) return null
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().readText()
        val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        return output.trimEnd('\n').takeIf { finished && process.exitValue() == 0 }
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

    /**
     * The paths that `git -C dir args` prints, where [args] include `-z`. Without `-z`, Git puts a path with a
     * non-ASCII character, a quote, a backslash, or a control character in C quotes, which no caller can match.
     */
    fun paths(
        dir: Path,
        vararg args: String
    ): List<String>? = run(dir, *args)?.split('\u0000')?.filter { it.isNotEmpty() }

    /** The files that Git tracks in the worktree [root], relative to the root. */
    fun trackedFiles(root: Path): List<String> = paths(root, "ls-files", "-z").orEmpty()

    /** The commit at HEAD of each worktree of the repository of [dir], by the real path of the root of the worktree. */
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

    /** The files that the commit [revision] adds or changes, relative to the root of the worktree [root]. */
    fun commitFiles(
        root: Path,
        revision: String
    ): List<String> =
        paths(root, "diff-tree", "-z", "--no-commit-id", "--name-only", "-r", "--root", "--diff-filter=d", revision)
            .orEmpty()
}
