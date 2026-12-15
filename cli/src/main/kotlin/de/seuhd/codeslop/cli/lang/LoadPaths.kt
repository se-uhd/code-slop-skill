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

    /**
     * The pattern of the path of [segments] relative to [directory], or null for a path out of the root. `..` stands
     * for the parent folder and `*` for any name, and `*` as a folder does not match a folder with a leading dot.
     */
    fun relative(
        directory: String,
        segments: List<String>
    ): Regex? {
        val parts = ArrayDeque(folders(directory).map(Regex::escape))
        for ((index, name) in segments.withIndex()) {
            if (name == "..") {
                parts.removeLastOrNull() ?: return null
            } else if (name !in EMPTY) {
                parts.addLast(if (index == segments.lastIndex) segment(name) else folder(name))
            }
        }
        return Regex(parts.joinToString("/"))
    }

    /** The pattern of exactly the [paths]. */
    fun exactly(paths: List<String>): Regex = Regex(paths.distinct().joinToString("|") { Regex.escape(it) })

    /** The pattern of the paths that end with the segments of [tail], such as `tests/x.bash` in any directory. */
    fun ending(tail: String): Regex = Regex("(?:.*/)?" + Regex.escape(tail))

    /**
     * A path in any directory from its [segments]: the leading `.`, `..`, and `*` are any folders, a later `*` any
     * name, and `.` or an empty segment does not add a folder. A folder with a leading dot matches a `*` only before
     * the first named segment on the path of [directory]. A `*` file name matches `.env`.
     */
    fun anywhere(
        segments: List<String>,
        directory: String
    ): Regex {
        val named = segments.dropWhile { it in LEADING }.filter { it !in EMPTY }.ifEmpty { listOf("*") }
        val expanded = segments.any { '*' in it }
        val path = (named.dropLast(1).map(::folder) + segment(named.last())).joinToString("/")
        return Regex(directories(directory, expanded) + path)
    }

    private fun segment(name: String): String {
        val parts = name.split(STARS).map(Regex::escape)
        if (parts.size == 1) return parts.single()
        val inner = parts.subList(1, parts.size - 1).joinToString("", transform = ::firstOccurrence)
        return parts.first() + inner + "[^/]*" + parts.last()
    }

    private fun firstOccurrence(part: String): String = "(?>[^/]*?$part)"

    private fun folders(directory: String): List<String> =
        if (directory.isEmpty()) emptyList() else directory.split('/')

    private fun folder(name: String): String = if (name.startsWith("*")) NO_DOT + segment(name) else segment(name)

    private fun directories(
        directory: String,
        noDotFolders: Boolean
    ): String {
        val parts = folders(directory)
        val own = parts.indices.map { Regex.escape(parts.take(it + 1).joinToString("/")) }
        val prefix = if (own.isEmpty()) "" else own.joinToString("|", "(?:(?:", ")/)?")
        return if (noDotFolders) "$prefix(?:$NO_DOT[^/]+/)*" else "(?:.*/)?"
    }

    private const val NO_DOT = "(?!\\.)"

    private val EMPTY = setOf("", ".")

    private val LEADING = EMPTY + setOf("..", "*")

    private val STARS = Regex("\\*+")
}
