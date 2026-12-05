package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException

/**
 * The table `[review]` of `code-slop.toml` (ADR 016). Each key has the default of `docs/checks.md`, and a key that the
 * table does not know, a value of the wrong type, and a limit below 0 throw a [ConfigException] that names the key.
 */
class ReviewConfig(
    config: Config
) {
    private val table = config.table(TABLE)

    init {
        val unknown = table.values.keys - KEYS
        if (unknown.isNotEmpty()) {
            throw ConfigException("[review] has the keys ${unknown.sorted().joinToString()}, which it does not know.")
        }
    }

    /** Whether the check of a push needs a review record. */
    val required: Boolean = table.bool("required") ?: false

    /** Whether a record without a witness of the subagents is refused. */
    val witnessed: Boolean = table.bool("witnessed") ?: false

    /** The remotes whose commits count as pushed, besides the remote of the push, such as the origin of a mirror. */
    val remotes: List<String> = table.strings("remotes").orEmpty()

    val verifyLines: Int = limit("verify-lines", DEFAULT_VERIFY_LINES)
    val shortLines: Int = limit("short-lines", DEFAULT_SHORT_LINES)

    private fun limit(
        key: String,
        default: Int
    ): Int {
        val value = table.int(key) ?: return default
        if (value < 0) throw ConfigException("[review] $key is $value, which is below 0.")
        return value
    }

    companion object {
        const val TABLE = "review"
        const val DEFAULT_VERIFY_LINES = 200
        const val DEFAULT_SHORT_LINES = 30
        private val KEYS =
            setOf(
                "required",
                "remotes",
                "witnessed",
                "verify-lines",
                "short-lines"
            )
    }
}
