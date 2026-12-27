package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.GitBlobs

/** Reads diffs and file contents in the repository of [trees]. */
class Diffs(
    private val trees: Trees
) {
    private val root = trees.root
    private val emptyTree get() = trees.emptyTree

    /**
     * The lines that a diff removes from one file and adds to it. [mode] is true when the diff changes the file mode,
     * or when the file has a mode other than 100644.
     */
    data class Change(
        val removed: List<String>,
        val added: List<String>,
        val mode: Boolean
    )

    /**
     * The changed files from the tree [from] to the tree [to], each with its number of added and removed lines, or null
     * when Git fails. A binary file has no lines and maps to null. Its content decides, whatever attribute marks it: a
     * file is binary when either of its blobs is, and the lines of a text file are those of `git diff --text`.
     */
    fun changes(
        from: String,
        to: String
    ): Map<String, Int?>? {
        val raw = Git.paths(root, "diff", *PLAIN, "--no-renames", "--raw", "--no-abbrev", "-z", from, to)
        val numstat = Git.paths(root, "diff", *PLAIN, "--no-renames", "--numstat", "-z", from, to)
        val blobs = raw.orEmpty().windowed(2, 2).associate { [header, path] -> path to blobs(header) }
        val binary = raw?.let { GitBlobs.binary(root, blobs.values.flatten()) }
        if (numstat == null || binary == null) return null
        return numstat.associate { record ->
            val [added, removed, path] = record.split('\t', limit = NUMSTAT_FIELDS)
            path to
                when {
                    blobs[path].orEmpty().any { it in binary } -> null
                    added != "-" -> added.toInt() + removed.toInt()
                    else -> change(from, to, path).let { it.removed.size + it.added.size }
                }
        }
    }

    // External: https://git-scm.com/docs/git-diff#_raw_output_format the fields of a line of --raw, where the mode
    // 000000 marks the side without a file and 160000 a submodule, whose commit is no blob of the repository
    private fun blobs(header: String): List<String> {
        val [oldMode, newMode, oldId, newId] = header.removePrefix(":").split(' ')
        return listOf(oldMode to oldId, newMode to newId)
            .filter { [mode, _] -> mode != NO_FILE && mode != GITLINK }
            .map { it.second }
    }

    /**
     * The lines of [path] that the diff from [from] to [to] removes and adds, with a binary file diffed as text. Only
     * lines in a hunk count, which leaves out the file header. A line ends at a line feed, as in Git, and drops the
     * carriage return before it but keeps one inside it.
     */
    fun change(
        from: String,
        to: String,
        path: String
    ): Change {
        val removed = mutableListOf<String>()
        val added = mutableListOf<String>()
        var inHunk = false
        var mode = false
        val diff =
            Git
                .run(root, "diff", *PLAIN, *SINGLE, from, to, "--", path)
                .orEmpty()
        for (line in diff.split('\n').map { it.removeSuffix("\r") }) {
            when {
                line.startsWith("diff ") -> inHunk = false
                line.startsWith("@@") -> inHunk = true
                inHunk && line.startsWith("-") -> removed += line.substring(1)
                inHunk && line.startsWith("+") -> added += line.substring(1)
                MODE.matches(line) -> mode = true
            }
        }
        return Change(removed, added, mode)
    }

    /** The text of [path] in [revision], or null when [path] is not in [revision]. */
    fun text(
        revision: String,
        path: String
    ): String? =
        if (revision ==
            emptyTree
        ) {
            null
        } else {
            Git.exec(root, listOf("show", "$revision:$path"))?.takeIf { it.code == 0 }?.text
        }

    /** The object ID of [path] in [revision], or null when [path] is not in [revision]. */
    fun blob(
        revision: String,
        path: String
    ): String? = if (revision == emptyTree) null else Git.run(root, "rev-parse", "-q", "--verify", "$revision:$path")

    /** The object ID that Git gives [text] as a file. */
    fun hash(text: String): String? = Git.exec(root, listOf("hash-object", "--stdin"), input = text.toByteArray())?.text

    private companion object {
        // External: https://git-scm.com/docs/git-diff#_other_diff_formats a line of --numstat holds the added lines,
        // the deleted lines, and the path
        const val NUMSTAT_FIELDS = 3
        const val NO_FILE = "000000"
        const val GITLINK = "160000"

        // ADR-009 a diff of the whole tree without an external diff program, colors, or text conversion, and with the
        // submodules that the user configuration or .gitmodules ignores
        private val PLAIN =
            arrayOf("--no-ext-diff", "--no-color", "--no-textconv", "--ignore-submodules=none", "--no-relative")

        // ADR-009 the changed lines of one file without context, with a binary file diffed as text and a submodule
        // shown as its commits
        private val SINGLE = arrayOf("--text", "--submodule=short", "--no-renames", "-U0")

        // ADR-009 a file header line that changes the mode, or that gives a mode other than 100644
        private val MODE =
            Regex("""^(?:old mode|new mode) .*|^(?:new|deleted) file mode (?!100644$).*|^index \S+ (?!100644$)\d+$""")
    }
}
