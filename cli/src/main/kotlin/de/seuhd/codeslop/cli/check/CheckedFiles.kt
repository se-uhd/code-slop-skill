package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendored.VendoredCopy
import java.nio.file.Path

/**
 * The files of the repository at [root] that `check-comments` reads. The check skips the copies that
 * `install-vendored-copy` manages, test data, and the files that a language adapter declares as generated, because the
 * text of these files must stay as it is.
 */
class CheckedFiles(
    private val root: Path,
    config: Config
) {
    private val skipped =
        listOf("**/fixtures/**", "**/__fixtures__/**", "**/testdata/**", "**/test/resources/**").map(::Glob)
    private val copy by lazy { VendoredCopy.of(root, config, BuildVersion.CURRENT) }
    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()

    /**
     * Whether the check reads the file at [path] relative to the root. It skips test data, the copies of
     * `install-vendored-copy`, and the generated files that the adapter of its language declares.
     */
    fun reads(path: String): Boolean = !skipped.matches(path) && copy?.isCopy(path) != true && !generated(path)

    /**
     * The files among [requested], or among the files that Git tracks or would track when [requested] is null, that the
     * check reads and [exclude] does not match, relative to the root and sorted.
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
