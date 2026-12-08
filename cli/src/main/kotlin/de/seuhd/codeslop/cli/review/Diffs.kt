package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git

/** The diffs, the files, and the authors of the lines of the commits of [trees]. */
class Diffs(
    private val trees: Trees
) {
    private val root = trees.root
    private val emptyTree get() = trees.emptyTree

    /**
     * The texts of the lines that a diff removes from a file and adds to it. [mode] is true when the diff changes the
     * mode of the file, or when the file has a mode other than 100644.
     */
    data class Change(
        val removed: List<String>,
        val added: List<String>,
        val mode: Boolean
    )

    /** The changed lines of each file from the tree [from] to the tree [to]: the added and the removed lines. */
    fun changedLines(
        from: String,
        to: String
    ): Map<String, Int> =
        Git
            .run(root, "diff", *PLAIN, "--no-renames", "--numstat", "-z", from, to)
            ?.split('\u0000')
            ?.mapNotNull { line ->
                val fields = line.split('\t', limit = NUMSTAT_FIELDS)
                if (fields.size < NUMSTAT_FIELDS) return@mapNotNull null
                val count = (fields[0].toIntOrNull() ?: 1) + (fields[1].toIntOrNull() ?: 0)
                fields[2] to count
            }?.toMap()
            .orEmpty()

    /**
     * The lines of [path] that the diff from [from] to [to] removes and adds, with the bytes of a binary file as text.
     * A changed line is in a hunk, so that the header of a file does not count. A line ends at a line feed, as in Git,
     * and loses the carriage return before it. A carriage return in the line stays in its text.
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
                .run(root, "--literal-pathspecs", "diff", *PLAIN, *SINGLE, from, to, "--", path)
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

    /** The text of [path] in [revision], or null when it has no such file. */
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

    /** The object of [path] in [revision], or null when it has no such file. */
    fun blob(
        revision: String,
        path: String
    ): String? = if (revision == emptyTree) null else Git.run(root, "rev-parse", "-q", "--verify", "$revision:$path")

    /** The object ID that Git gives [text] as a file. */
    fun hash(text: String): String? = Git.exec(root, listOf("hash-object", "--stdin"), input = text)?.text

    /** The commits that last changed the lines [start] to [end] of [path] in [commit], or in the working tree. */
    fun blame(
        commit: String?,
        path: String,
        start: Int,
        end: Int
    ): Set<String>? {
        val args =
            buildList {
                addAll(listOf("blame", "--porcelain", "-L", "$start,$end"))
                addAll(listOfNotNull(commit))
                addAll(listOf("--", path))
            }
        return Git
            .run(root, *args.toTypedArray())
            ?.lines()
            ?.mapNotNull { BLAME.find(it)?.groupValues?.get(1) }
            ?.toSet()
    }

    private companion object {
        const val NUMSTAT_FIELDS = 3

        // ADR-016 the diff of the whole tree that Git writes without the external program, the colors, the text
        // conversion, and the submodules that the configuration of the user or .gitmodules leaves out
        private val PLAIN =
            arrayOf("--no-ext-diff", "--no-color", "--no-textconv", "--ignore-submodules=none", "--no-relative")

        // ADR-016 the lines of one file, with the bytes of a binary file as text and a submodule as its commits
        private val SINGLE = arrayOf("--text", "--submodule=short", "--no-renames", "-U0")

        // ADR-016 a line of the header of a file that changes its mode, or that gives a mode other than 100644
        private val MODE =
            Regex("""^(?:old mode|new mode) .*|^(?:new|deleted) file mode (?!100644$).*|^index \S+ (?!100644$)\d+$""")

        private val BLAME = Regex("""^([0-9a-f]{40,64}) \d+ \d+""")
    }
}
