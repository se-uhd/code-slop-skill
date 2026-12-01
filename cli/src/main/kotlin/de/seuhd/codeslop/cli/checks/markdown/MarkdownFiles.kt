package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * The Markdown files that `check-markdown` reads: the files that Git tracks or would track, and outside a Git
 * repository the files on disk without build output. The globs of `[markdown] exclude` leave out further files, also
 * files that Git tracks. An ignored file stays out in every configuration.
 */
object MarkdownFiles {
    /**
     * The problems of [table], the table `[markdown]`: a removed key, with a message that names its replacement, and
     * an `exclude` that is no array of strings.
     */
    fun problems(table: Config): List<String> {
        val globs = table.value(EXCLUDE)
        val typed = globs == null || (globs is List<*> && globs.all { it is String })
        val type = "[markdown] $EXCLUDE is no array of globs, as in $EXCLUDE = [\"docs/generated/**\"]."
        return REMOVED.filterKeys { it in table.values }.values + listOfNotNull(type.takeUnless { typed })
    }

    /**
     * The paths of the Markdown files of [root], relative to it, without the globs of `exclude` in [table], and
     * outside a Git repository without build output.
     */
    fun of(
        root: Path,
        table: Config
    ): List<String> {
        val listed = Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.md")
        val excluded = ((if (listed == null) OUTSIDE else emptyList()) + table.strings(EXCLUDE).orEmpty()).map(::Glob)
        return (listed?.distinct() ?: walk(root)).filter { path ->
            excluded.none { it.matches(path) } && root.resolve(path).isRegularFile()
        }
    }

    private fun walk(root: Path): List<String> =
        Files.walk(root).use { walk ->
            walk
                .filter { it.isRegularFile() && it.name.endsWith(".md") }
                .map { root.relativize(it).invariantSeparatorsPathString }
                .sorted()
                .toList()
        }

    private const val EXCLUDE = "exclude"
    private val OUTSIDE = listOf(".git/**", "**/build/**", "**/.gradle/**", "**/node_modules/**")
    private val REMOVED =
        mapOf(
            "files" to
                "[markdown] has no setting files. check-markdown reads only the Markdown files that Git does not " +
                "ignore. List the files to leave out in [markdown] $EXCLUDE.",
            "tree-exclude" to "[markdown] has no setting tree-exclude. Move its globs to [markdown] $EXCLUDE."
        )
}
