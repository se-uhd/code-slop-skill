package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/** What the baseline needs from the history: the renamed files, and the path of the baseline at a revision. */
object Renames {
    /** The files that Git sees as renamed between [revision] and the working tree, as old path to new path. */
    fun since(
        root: Path,
        revision: String
    ): Map<String, String> {
        val fields = Git.run(root, "diff", "-M", "--name-status", "-z", revision, "--")?.split('\u0000').orEmpty()
        val renames = mutableMapOf<String, String>()
        var index = 0
        while (index < fields.size) {
            val status = fields[index]
            if (status.startsWith("R") && index + 2 < fields.size) renames[fields[index + 1]] = fields[index + 2]
            index += if (status.startsWith("R") || status.startsWith("C")) RENAME_FIELDS else 2
        }
        return renames
    }

    /** The renames since the commit that last changed the baseline at [path], or since HEAD for a new baseline. */
    fun ofBaseline(
        root: Path,
        path: String
    ): Map<String, String> {
        val commit = Git.run(root, "log", "-1", "--format=%H", "--", path)?.ifBlank { null } ?: "HEAD"
        return since(root, commit)
    }

    /** The path of the baseline that the configuration at [revision] names, or the default path. */
    fun baselinePathAt(
        root: Path,
        revision: String
    ): String =
        Config.FILE_NAMES
            .firstNotNullOfOrNull { Git.run(root, "show", "$revision:$it") }
            ?.let { Config(Toml.parse(it)).string("tests.baseline") }
            ?: Baseline.DEFAULT_PATH

    /** The fields of a rename or a copy in `--name-status -z`: the status, the old path, and the new path. */
    private const val RENAME_FIELDS = 3
}
