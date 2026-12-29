package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.io.IOException
import java.nio.file.Path

/** Reads what the baseline needs from the Git history: the renamed files and the baseline path at a revision. */
object Renames {
    /** The files that Git reports as renamed between [revision] and the working tree, as old path to new path. */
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

    /**
     * The baseline path that the configuration at [revision] sets, or the default path. Throws [IOException] for a
     * configuration that Git cannot read, such as after a failed fetch in a partial clone.
     */
    fun baselinePathAt(
        root: Path,
        revision: String
    ): String {
        val config = Config.committed(root, revision)
        if (config === Config.UNREADABLE) throw IOException("Git cannot read the configuration of $revision. $FETCH")
        return Baseline.path(config)
    }

    /**
     * The text of the baseline at [path] in [revision], or null without a baseline. Throws [IOException] for a baseline
     * that the revision holds and Git cannot read, such as after a failed fetch in a partial clone.
     */
    fun baselineAt(
        root: Path,
        revision: String,
        path: String
    ): String? {
        val text = Git.exec(root, listOf("show", "$revision:$path"))?.takeIf { it.code == 0 }?.content
        val listed = Git.run(root, "ls-tree", "--full-tree", revision, "--", path)
        if (text == null && !listed.isNullOrEmpty()) throw IOException("Git cannot read $path of $revision. $FETCH")
        return text
    }

    private const val FETCH = "In a partial clone, Git has to fetch the file from the remote."

    // External: https://git-scm.com/docs/git-diff#_raw_output_format with -z, a rename or a copy has three fields: the
    // status, the source path, and the destination path
    private const val RENAME_FIELDS = 3
}
