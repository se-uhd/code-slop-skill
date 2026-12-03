package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendor.Layout
import de.seuhd.codeslop.cli.writing.WritingExclusion
import java.nio.file.Path

/**
 * The files of the repository at [root] that `check-comments`, `check-messages`, and the writing rules read, also in
 * `code-slop writing`. The copies that `vendor` manages, test data, the generated files of a language adapter, and the
 * files of `[writing] exclude` keep their wording, so that each of these checks leaves them out.
 */
class CheckedFiles(
    private val root: Path,
    config: Config
) {
    /** The entries of `[writing] exclude`, which the checks leave out with a reason. */
    val exclusions: List<WritingExclusion> = WritingExclusion.of(config.table("writing"))
    private val skipped =
        exclusions.map { Glob(it.path) } +
            listOf("**/fixtures/**", "**/__fixtures__/**", "**/testdata/**", "**/test/resources/**").map(::Glob)
    private val layout = Layout(config.table("vendor"), Resources.bundled(), "")
    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    /**
     * Whether the checks read the file at [path] relative to the root: a file outside `[writing] exclude`, the test
     * data, the copies of `vendor`, and the generated files that the adapter of its language declares.
     */
    fun reads(path: String): Boolean = !skipped.matches(path) && !layout.manages(path) && !generated(path)

    /**
     * The files among [requested], or among the files that Git tracks or would track when [requested] is null, that the
     * checks read and [exclude] does not match, relative to the root and sorted.
     */
    fun of(
        requested: List<Path>?,
        exclude: List<Glob> = emptyList()
    ): List<String> {
        val paths =
            requested?.map { RepositoryPaths.relative(root, it) }
                ?: Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard").orEmpty()
        return paths.filter { path -> reads(path) && !exclude.matches(path) }.distinct().sorted()
    }

    private fun generated(path: String): Boolean {
        val language = Languages.of(root, path) ?: return false
        return generated.getOrPut(language) { language.generated.map(::Glob) }.matches(path)
    }

    private fun List<Glob>.matches(path: String): Boolean = any { it.matches(path) }
}
