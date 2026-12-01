package de.seuhd.codeslop.cli.util

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.streams.asSequence

/**
 * The files that the path arguments of a command name. A file stays as it is. A folder stands for the files below it
 * that Git lists, tracked or untracked and not ignored, and outside a Git repository for every file below it.
 */
object PathArguments {
    /**
     * The files of [paths], which are relative to [root] or absolute, or null without paths, which stands for the whole
     * repository. A folder without files gives an empty list, which leaves nothing to check.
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
