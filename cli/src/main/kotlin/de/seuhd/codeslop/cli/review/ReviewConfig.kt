package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Glob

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

    /** The paths whose changes are exempt, each with a pattern that every changed line matches, or any line. */
    val exempt: List<Exemption> = exemptions()

    val verifyLines: Int = limit("verify-lines", DEFAULT_VERIFY_LINES)
    val shortLines: Int = limit("short-lines", DEFAULT_SHORT_LINES)
    val remindCommits: Int = limit("remind-commits", DEFAULT_REMIND_COMMITS)
    val remindHours: Int = limit("remind-hours", DEFAULT_REMIND_HOURS)

    /** A path of `[review] exempt` with the pattern of its changed lines, or null for any line. */
    class Exemption(
        val path: Glob,
        val lines: Regex?
    )

    private fun limit(
        key: String,
        default: Int
    ): Int {
        val value = table.int(key) ?: return default
        if (value < 0) throw ConfigException("[review] $key is $value, which is below 0.")
        return value
    }

    private fun exemptions(): List<Exemption> {
        val value = table.value("exempt") ?: return emptyList()
        return (value as? List<*> ?: throw ConfigException(EXEMPT)).map(::exemption)
    }

    private fun exemption(entry: Any?): Exemption {
        val fields = entry as? Map<*, *>
        val path = entry as? String ?: fields?.get("path") as? String
        val lines = fields?.get("lines")
        val pattern = (lines as? String)?.let { runCatching { Regex(it) }.getOrNull() }
        if (path == null || (lines != null && pattern == null)) {
            throw ConfigException(if (path != null && lines is String) "[review] exempt: $lines $NO_REGEX" else EXEMPT)
        }
        return Exemption(Glob(path), pattern)
    }

    companion object {
        const val TABLE = "review"
        const val DEFAULT_VERIFY_LINES = 200
        const val DEFAULT_SHORT_LINES = 30
        const val DEFAULT_REMIND_COMMITS = 5
        const val DEFAULT_REMIND_HOURS = 24
        private val KEYS =
            setOf(
                "required",
                "exempt",
                "remotes",
                "witnessed",
                "verify-lines",
                "short-lines",
                "remind-commits",
                "remind-hours"
            )
        private const val EXEMPT =
            "[review] exempt is an array of globs or of tables { path = \"<glob>\", lines = \"<pattern>\" }."
        private const val NO_REGEX = "is no regular expression."
    }
}
