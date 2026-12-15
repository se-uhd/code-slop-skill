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
     * Whether [name], split at `_` and before a capital after a lowercase letter or digit, is the name of a limit. One
     * part is then a limit word, as in `MAX_TITLE`, or the last of two or more parts is a plural unit of time, as in
     * `CACHE_SECONDS`. A name that starts with one of [prefixes] also counts.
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
