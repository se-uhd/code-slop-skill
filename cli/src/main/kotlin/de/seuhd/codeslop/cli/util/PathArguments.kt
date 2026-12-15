package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.streams.asSequence

/**
 * Expands the path arguments of a command into files. A file stays as it is. A folder becomes the files below it that
 * Git lists as tracked or as untracked and not ignored, or every file below it outside a Git repository.
 */
object PathArguments {
    /**
     * The files that [paths] name, relative to [root] or absolute. Without paths, it returns null, which stands for the
     * whole repository. A folder without files gives an empty list, which leaves nothing to check.
     */
    fun files(
        root: Path,
        paths: List<String>
    ): List<String>? =
        paths.takeIf { it.isNotEmpty() }?.flatMap { path ->
            val folder = root.resolve(path)
            if (Files.isDirectory(folder)) below(root, path, folder) else listOf(path)
        }

    private fun below(
        root: Path,
        path: String,
        folder: Path
    ): List<String> {
        val listed =
            Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", path)
                ?: Files.walk(folder).use { files ->
                    files.asSequence().map { root.relativize(it).invariantSeparatorsPathString }.toList()
                }
        return listed.filter { Files.isRegularFile(root.resolve(it)) }.sorted()
    }
}
