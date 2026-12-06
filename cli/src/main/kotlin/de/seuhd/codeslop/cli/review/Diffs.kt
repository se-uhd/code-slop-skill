package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.util.Git

/** The diffs, the files, and the authors of the lines of the commits of [trees]. */
class Diffs(
    private val trees: Trees
) {
    private val root = trees.root
    private val emptyTree get() = trees.emptyTree

    /** A changed line: its number in the old or the new version of its file, and its text. */
    data class Line(
        val number: Int,
        val text: String
    )

    /** The lines that a diff removes from a file and adds to it. */
    data class Change(
        val removed: List<Line>,
        val added: List<Line>
    )

    /** The changed lines of each file from the tree [from] to the tree [to]: the added and the removed lines. */
    fun changedLines(
        from: String,
        to: String
    ): Map<String, Int> =
        Git
            .run(root, "diff", "--no-renames", "--numstat", from, to)
            ?.lines()
            ?.mapNotNull { line ->
                val fields = line.split('\t', limit = NUMSTAT_FIELDS)
                if (fields.size < NUMSTAT_FIELDS) return@mapNotNull null
                val count = (fields[0].toIntOrNull() ?: 1) + (fields[1].toIntOrNull() ?: 0)
                fields[2] to count
            }?.toMap()
            .orEmpty()

    /**
     * The lines of [path] that the diff from [from] to [to] removes and adds. A line ends at a line feed, as in Git,
     * and loses the carriage return before it. A carriage return in the line stays in its text.
     */
    fun change(
        from: String,
        to: String,
        path: String
    ): Change {
        val removed = mutableListOf<Line>()
        val added = mutableListOf<Line>()
        var old = 0
        var new = 0
        val diff = Git.run(root, "diff", "--no-renames", "-U0", from, to, "--", path).orEmpty()
        for (line in diff.split('\n').map { it.removeSuffix("\r") }) {
            val hunk = HUNK.find(line)
            when {
                hunk != null -> {
                    old = hunk.groupValues[1].toInt()
                    new = hunk.groupValues[2].toInt()
                }

                line.startsWith("---") || line.startsWith("+++") -> {}

                line.startsWith("-") -> {
                    removed += Line(old++, line.substring(1))
                }

                line.startsWith("+") -> {
                    added += Line(new++, line.substring(1))
                }
            }
        }
        return Change(removed, added)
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
        private val HUNK = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")
        private val BLAME = Regex("""^([0-9a-f]{40,64}) \d+ \d+""")
    }
}
