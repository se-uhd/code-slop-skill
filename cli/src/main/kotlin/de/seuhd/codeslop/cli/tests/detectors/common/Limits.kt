package de.seuhd.codeslop.cli.tests.detectors.common

internal object Limits {
    private val WORDS = setOf("max", "min", "maximum", "minimum", "limit")
    private val UNITS =
        setOf(
            "ms",
            "millis",
            "milliseconds",
            "micros",
            "microseconds",
            "nanos",
            "nanoseconds",
            "sec",
            "secs",
            "seconds",
            "mins",
            "minutes",
            "hours",
            "days",
            "weeks",
            "months",
            "years"
        )
    private val PARTS = Regex("_|(?<=[a-z0-9])(?=[A-Z])")

    /**
     * Whether [name] names a limit: one of its parts, split at `_` and at a capital after a small letter, is a word of
     * a limit, such as `MAX_TITLE`. The last of two or more parts can also be a unit of time in the plural, such as
     * `CACHE_SECONDS`, and [prefixes] add names.
     */
    fun limit(
        name: String,
        prefixes: List<String>
    ): Boolean {
        val parts = name.split(PARTS).filter { it.isNotEmpty() }.map { it.lowercase() }
        val candidates =
            prefixes.asSequence().map { name.startsWith(it) } + parts.asSequence().map { it in WORDS } +
                (parts.size > 1 && parts.last() in UNITS)
        return true in candidates
    }
}
