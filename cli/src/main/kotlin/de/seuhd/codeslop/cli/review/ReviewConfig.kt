package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.Glob

/**
 * The `[review]` table of `code-slop.toml` (ADR 016). Each key has the default that `docs/checks.md` gives. An unknown
 * key, a value of the wrong type, or a limit below 0 throws a [ConfigException] that names the key. [stricter] merges
 * the tables of two commits into the stricter rules of both. [requires] reads only `required` and counts a value of
 * the wrong type as one that requires review records.
 */
class ReviewConfig private constructor(
    /** Whether a push needs review records that cover it. */
    val required: Boolean,
    /** Whether an unwitnessed record is refused. */
    val witnessed: Boolean,
    /** Other remotes, such as the origin of a mirror, with commits that the check treats as already pushed. */
    val remotes: List<String>,
    /** The exempt paths, each with a pattern that every changed line must match, or null for any line. */
    val exempt: List<Exemption>,
    val verifyLines: Int,
    val shortLines: Int,
    val remindCommits: Int,
    val remindHours: Int
) {
    /** An entry of `[review] exempt`: a path, and the pattern for its changed lines or null for any line. */
    class Exemption(
        private val glob: String,
        private val pattern: String?
    ) {
        val path: Glob = Glob(glob)
        val lines: Regex? = pattern?.let(::Regex)

        /** The text of the entry, which [stricter] compares to find the entries that two tables share. */
        val key: String get() = "$glob\u0000${pattern.orEmpty()}"
    }

    /**
     * The stricter rules of this table and [other]. A review is required, or must be witnessed, when either table
     * requires it. Each limit takes the lower value, and only the remotes and exemptions in both tables apply.
     */
    fun stricter(other: ReviewConfig): ReviewConfig =
        ReviewConfig(
            required = required || other.required,
            witnessed = witnessed || other.witnessed,
            remotes = remotes.filter { it in other.remotes },
            exempt = exempt.filter { entry -> other.exempt.any { it.key == entry.key } },
            verifyLines = minOf(verifyLines, other.verifyLines),
            shortLines = minOf(shortLines, other.shortLines),
            remindCommits = minOf(remindCommits, other.remindCommits),
            remindHours = minOf(remindHours, other.remindHours)
        )

    companion object {
        const val TABLE = "review"

        /** The key of [required] in a configuration. */
        const val REQUIRED = "$TABLE.required"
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
        private const val NO_REGEX = "is not a regular expression."

        /** The `[review]` table of [config]. */
        operator fun invoke(config: Config): ReviewConfig {
            val table = config.table(TABLE)
            val unknown = table.values.keys - KEYS
            if (unknown.isNotEmpty()) {
                throw ConfigException(
                    "[review] has the unknown keys ${unknown.sorted().joinToString()}."
                )
            }
            return ReviewConfig(
                required = table.bool("required") ?: false,
                witnessed = table.bool("witnessed") ?: false,
                remotes = table.strings("remotes").orEmpty(),
                exempt = exemptions(table),
                verifyLines = limit(table, "verify-lines", DEFAULT_VERIFY_LINES),
                shortLines = limit(table, "short-lines", DEFAULT_SHORT_LINES),
                remindCommits = limit(table, "remind-commits", DEFAULT_REMIND_COMMITS),
                remindHours = limit(table, "remind-hours", DEFAULT_REMIND_HOURS)
            )
        }

        /**
         * Whether [config] requires review records, read for the hooks and `review-record` without failing: with
         * `required = true`, or with a value of another type (ADR 016). It reads no other key of the table.
         */
        fun requires(config: Config): Boolean =
            try {
                config.bool(REQUIRED) == true
            } catch (_: ConfigException) {
                true
            }

        private fun limit(
            table: Config,
            key: String,
            default: Int
        ): Int {
            val value = table.int(key) ?: return default
            if (value < 0) throw ConfigException("[review] $key is $value, which is below 0.")
            return value
        }

        private fun exemptions(table: Config): List<Exemption> {
            val value = table.value("exempt") ?: return emptyList()
            return (value as? List<*> ?: throw ConfigException(EXEMPT)).map(::exemption)
        }

        private fun exemption(entry: Any?): Exemption {
            val fields = entry as? Map<*, *>
            val path = entry as? String ?: fields?.get("path") as? String
            val lines = fields?.get("lines")
            val pattern = (lines as? String)?.takeIf { runCatching { Regex(it) }.isSuccess }
            if (path == null || (lines != null && pattern == null)) {
                throw ConfigException(
                    if (path != null &&
                        lines is String
                    ) {
                        "[review] exempt: $lines $NO_REGEX"
                    } else {
                        EXEMPT
                    }
                )
            }
            return Exemption(path, pattern)
        }
    }
}
