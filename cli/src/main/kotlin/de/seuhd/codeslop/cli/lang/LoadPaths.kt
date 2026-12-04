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
     * The pattern of a path in any directory, from its [segments], where `*` matches any name. The segments before the
     * first named one, such as `..` or `*`, can be any directories, and no named segment matches any file.
     */
    fun anywhere(segments: List<String>): Regex {
        val named = segments.dropWhile { it in LEADING }.filter { it != "." }.ifEmpty { listOf("*") }
        val path = named.joinToString("/") { it.split('*').joinToString("[^/]*", transform = Regex::escape) }
        return Regex("(?:.*/)?$path")
    }

    private val LEADING = setOf("", ".", "..", "*")
}
