package de.seuhd.codeslop.cli.tests.detectors.common

internal object Limits {
    private val WORDS = setOf("max", "min", "maximum", "minimum", "limit")
    private val PARTS = Regex("_|(?<=[a-z0-9])(?=[A-Z])")

    /**
     * Whether a part of [name], split at `_` and at a capital after a small letter, is a word of a limit, such as
     * `MAX_TITLE` or `TITLE_LIMIT`, or whether [name] starts with one of [prefixes].
     */
    fun limit(
        name: String,
        prefixes: List<String>
    ): Boolean {
        val candidates =
            prefixes.asSequence().map { name.startsWith(it) } +
                name.splitToSequence(PARTS).map { it.lowercase() in WORDS }
        return true in candidates
    }
}
