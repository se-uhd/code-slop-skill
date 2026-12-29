package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.CheckedFiles
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.DiskFiles
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries

/**
 * The Markdown files that `check-markdown` reads: the files that Git tracks or would track, or, outside a Git
 * repository, the files on disk except build output. A Markdown file has the extension `.md` in any case, as the hooks
 * read it. The globs of `[markdown] exclude` remove further files, including tracked ones. The check reads an ignored
 * file only when a call names it.
 */
object MarkdownFiles {
    /** The problems of [table], the table `[markdown]`: an `exclude` that is not an array of strings. */
    fun problems(table: Config): List<String> {
        val globs = table.value(EXCLUDE)
        val typed = globs == null || (globs is List<*> && globs.all { it is String })
        val type = "[markdown] $EXCLUDE is not an array of globs, such as $EXCLUDE = [\"docs/generated/**\"]."
        return listOfNotNull(type.takeUnless { typed })
    }

    /**
     * The paths of the Markdown files below [root], relative to it, except the globs of `exclude` in [table] and,
     * outside a Git repository, the build output. For each of the [given] files that Git ignores, they hold the
     * Markdown files on disk in its folder, because the numbers and the links of an ADR refer to the other ADRs.
     */
    fun of(
        root: Path,
        table: Config,
        given: List<String> = emptyList()
    ): List<String> {
        val listed =
            Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")?.filter(::markdown)
        val excluded = table.strings(EXCLUDE).orEmpty().map(::Glob)
        val ignored = given.filter { markdown(it) && root.resolve(it).isRegularFile() } - listed.orEmpty().toSet()
        val beside = ignored.map { root.resolve(it).parent }.distinct().flatMap { listed(root, it) }
        val found = listed ?: DiskFiles.below(root, skipped = CheckedFiles::leftOut).filter(::markdown)
        return (found + beside).distinct().filter { path ->
            excluded.none { it.matches(path) } && root.resolve(path).isRegularFile()
        }
    }

    /** Whether [path] names a Markdown file, by its extension `.md` in any case, for the checks and the hooks. */
    fun markdown(path: String): Boolean = path.lowercase().endsWith(".md")

    private fun listed(
        root: Path,
        folder: Path
    ): List<String> =
        folder
            .listDirectoryEntries()
            .map { root.relativize(it).invariantSeparatorsPathString }
            .filter(::markdown)
            .sorted()

    private const val EXCLUDE = "exclude"
}
