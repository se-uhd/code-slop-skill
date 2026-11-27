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
        vararg args: String,
    ): String? {
        if (!Files.isDirectory(dir)) return null
        val process =
            try {
                ProcessBuilder(listOf("git", "-C", dir.toString()) + args)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (_: java.io.IOException) {
                return null
            }
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        return if (process.exitValue() == 0) output.trimEnd('\n') else null
    }

    /** The root of the worktree that holds [dir]. */
    fun toplevel(dir: Path): Path? = run(dir, "rev-parse", "--show-toplevel")?.let { Path.of(it).toRealPath() }

    /** The common Git directory of the repository that holds [dir], the same for all of its worktrees. */
    fun commonDir(dir: Path): Path? =
        run(dir, "rev-parse", "--path-format=absolute", "--git-common-dir")?.let { Path.of(it).toRealPath() }

    /** Whether Git ignores [relative], a path relative to the worktree [root]. */
    fun ignored(
        root: Path,
        relative: String,
    ): Boolean = run(root, "check-ignore", "-q", "--", relative) != null

    /**
     * The files of the worktree [root] that differ from HEAD or that Git does not track and does not ignore, relative to
     * the root. Deleted files are left out.
     */
    fun changedFiles(root: Path): List<String> {
        val changed = run(root, "diff", "--name-only", "--diff-filter=d", "HEAD", "--")?.lines() ?: emptyList()
        val untracked = run(root, "ls-files", "--others", "--exclude-standard")?.lines() ?: emptyList()
        return (changed + untracked).filter { it.isNotBlank() }.distinct()
    }

    /** The files that Git tracks in the worktree [root], relative to the root. */
    fun trackedFiles(root: Path): List<String> = run(root, "ls-files")?.lines()?.filter { it.isNotBlank() } ?: emptyList()
}
