package de.seuhd.codeslop.cli.support

/** The rows that a command prints: `path:line: [kind] message`, `path: [kind] message`, or `[kind] message`. */
object OutputRows {
    /** The place and the kind of each line of [text] that is not blank, such as `"a.kt:3" to "fixed-wait"`. */
    fun placesAndKinds(text: String): List<Pair<String?, String>> =
        text.lines().filter { it.isNotBlank() }.map { row ->
            val match = checkNotNull(ROW.matchEntire(row)) { "The line is no row: $row" }
            match.groups[1]?.value to match.groupValues[2]
        }

    /** The kind of each line of [text] that is not blank, in their order. */
    fun kinds(text: String): List<String> = placesAndKinds(text).map { it.second }

    private val ROW = Regex("""(?:([^\[].*?): )?\[([a-z]+(?:-[a-z]+)*)] .*""")
}
