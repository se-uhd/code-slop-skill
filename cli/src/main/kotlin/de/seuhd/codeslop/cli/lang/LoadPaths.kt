package de.seuhd.codeslop.cli.lang

/** The paths of the files that a file loads, and the patterns of [LanguageAdapter.loads], relative to the root. */
object LoadPaths {
    /** The directory of the file at [path], or an empty text for a file in the root. */
    fun directory(path: String): String = path.substringBeforeLast('/', "")

    /** [relative] resolved against [directory], without `.` and `..`, or null when it leads out of the root. */
    fun resolve(
        directory: String,
        relative: String
    ): String? {
        val parts = ArrayDeque<String>()
        for (part in "$directory/$relative".split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull() ?: return null
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    /** The pattern of exactly the [paths]. */
    fun exactly(paths: List<String>): Regex = Regex(paths.distinct().joinToString("|") { Regex.escape(it) })

    /** The pattern of the paths that end with the segments of [tail], such as `tests/x.bash` in any directory. */
    fun ending(tail: String): Regex = Regex("(?:.*/)?" + Regex.escape(tail))

    /**
     * The pattern of a path in any directory, from its [segments], where `*` matches any name, and no named one any
     * file. With a `*`, a name that starts with a dot matches only in the leading folders on the path of [directory],
     * the folder of the file that loads. So `source "$REPO_DIR/$1"` reads no tools in `.claude`.
     */
    fun anywhere(
        segments: List<String>,
        directory: String = ""
    ): Regex {
        val named = segments.dropWhile { it in LEADING }.filter { it != "." }.ifEmpty { listOf("*") }
        val expanded = segments.any { '*' in it }
        val path = named.joinToString("/", transform = ::segment)
        return Regex(directories(directory, expanded) + path)
    }

    private fun segment(name: String): String {
        val pattern = name.split('*').joinToString("[^/]*", transform = Regex::escape)
        return if (name.startsWith("*")) NO_DOT + pattern else pattern
    }

    private fun directories(
        directory: String,
        expanded: Boolean
    ): String {
        val parts = directory.split('/').filter { it.isNotEmpty() }
        val own = parts.indices.map { Regex.escape(parts.take(it + 1).joinToString("/")) }
        val prefix = if (own.isEmpty()) "" else own.joinToString("|", "(?:(?:", ")/)?")
        return if (expanded) "$prefix(?:$NO_DOT[^/]+/)*" else "(?:.*/)?"
    }

    private const val NO_DOT = "(?!\\.)"

    private val LEADING = setOf("", ".", "..", "*")
}
