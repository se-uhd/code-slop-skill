package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.ConfigKeys
import de.seuhd.codeslop.cli.util.Glob

/**
 * The `[review]` table of `code-slop.toml` (ADR 009). Each key has the default that `docs/reviews/require-review.md`
 * gives. A key that no reader takes ([ConfigKeys]), a value of the wrong type, or a limit below 0 throws a
 * [ConfigException] that names the key, also in the configuration of a commit. [stricter] merges the tables of two
 * commits into the stricter rules of both. [requires] reads only `required` and counts a value of the wrong type as
 * one that requires review records.
 */
class ReviewConfig private constructor(
    /** Whether a push needs review records that cover it. */
    val required: Boolean,
    /** Other remotes, such as the origin of a mirror, with commits that the check treats as already pushed. */
    val remotes: List<String>,
    /** The exempt paths, each with a pattern that every changed line must match, or null for any line. */
    val exempt: List<Exemption>,
    val shortLines: Int,
    /** The globs of the files that hold instructions for an agent, such as `AGENTS.md` ([RuleCategories]). */
    val instructions: List<Glob>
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
     * The stricter rules of this table and [other]. A review is required when either table requires it. Each limit
     * takes the lower value, and only the remotes and exempt paths in both tables apply. A push does not read
     * [instructions], so they stay those of this table.
     */
    fun stricter(other: ReviewConfig): ReviewConfig =
        ReviewConfig(
            required = required || other.required,
            remotes = remotes.filter { it in other.remotes },
            exempt = exempt.filter { entry -> other.exempt.any { it.key == entry.key } },
            shortLines = minOf(shortLines, other.shortLines),
            instructions = instructions
        )

    companion object {
        const val TABLE = "review"

        /** The key of [required] in a configuration. */
        const val REQUIRED = "$TABLE.required"

        // External: https://google.github.io/eng-practices/review/developer/small-cls.html "100 lines is usually a
        // reasonable size for a CL", so one reviewer reads a change of fewer lines
        const val DEFAULT_SHORT_LINES = 100

        /** The instructions for an agent without `[review] instructions`: `AGENTS.md` in any folder. */
        val DEFAULT_INSTRUCTIONS = listOf(Glob("AGENTS.md"))
        private const val EXEMPT =
            "[review] exempt is an array of globs or of tables { path = \"<glob>\", lines = \"<pattern>\" }."
        private const val NO_REGEX = "is not a regular expression."

        /** The `[review]` table of [config]. */
        operator fun invoke(config: Config): ReviewConfig {
            val table = config.table(TABLE)
            val unknown = ConfigKeys.problems(config.values, table = TABLE)
            if (unknown.isNotEmpty()) throw ConfigException(unknown.joinToString(" "))
            return ReviewConfig(
                required = table.bool("required") ?: false,
                remotes = table.strings("remotes").orEmpty(),
                exempt = exemptions(table),
                shortLines = limit(table, "short-lines", DEFAULT_SHORT_LINES),
                instructions = table.strings("instructions")?.map(::Glob) ?: DEFAULT_INSTRUCTIONS
            )
        }

        /**
         * Whether [config] requires review records, read for the hooks and `write-review-record` without failing: with
         * `required = true`, or with a value of another type (ADR 009). It reads no other key of the table.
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
