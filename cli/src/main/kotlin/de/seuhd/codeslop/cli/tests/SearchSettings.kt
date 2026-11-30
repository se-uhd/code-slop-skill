package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config

/**
 * The searches of a repository in `[tests.searches]` of `code-slop.toml`, such as a helper of the tests that finds the
 * posts with a text. The table takes the keys `calls` and `present` of `[searches]` of a profile, and a `reason`, since
 * a search removes findings. A key that the table does not know, a value of the wrong type, a pattern that is no
 * regular expression, and a search without a reason of at least two words are problems. They fail a scan.
 */
object SearchSettings {
    /** The path of the table in the configuration. */
    const val TABLE = "tests.searches"

    /** The key of the patterns of the names of the calls that search for a text. */
    const val CALLS = "calls"

    /** The key of the matchers that pass when a search finds its text. */
    const val PRESENT = "present"

    private const val REASON = "reason"
    private val KEYS = listOf(CALLS, PRESENT, REASON)
    private val NAMES = KEYS.joinToString(", ")

    /** The searches of [config] for every test file, or none while the table has a problem. */
    fun of(config: Config): Profile.Searches =
        if (problems(config).isEmpty()) Profile.Searches.of(config.table(TABLE)) else Profile.Searches.NONE

    /**
     * The decision of [config] to read searches, such as `reads the searches withText of [tests.searches]`, with its
     * reason, or null for a table without searches or with a problem.
     */
    fun decision(config: Config): Pair<String, String>? {
        val table = config.table(TABLE)
        val calls = table.strings(CALLS).orEmpty()
        val present = table.strings(PRESENT).orEmpty()
        val read =
            listOfNotNull(
                "the searches ${calls.joinToString(", ")}".takeIf { calls.isNotEmpty() },
                "the matchers ${present.joinToString(", ")}".takeIf { present.isNotEmpty() }
            )
        val reason = table.string(REASON)?.trim().orEmpty()
        val decision = "reads ${read.joinToString(" and ")} of [tests.searches]"
        return (decision to reason).takeUnless { read.isEmpty() || problems(config).isNotEmpty() }
    }

    /** The problems of the table `[tests.searches]` of [config]. */
    fun problems(config: Config): List<String> =
        when (val table = config.value(TABLE)) {
            null -> {
                emptyList()
            }

            !is Map<*, *> -> {
                listOf("[tests.searches] is no table.")
            }

            else -> {
                buildList {
                    addAll((table.keys - KEYS.toSet()).map { "[tests.searches] has no setting $it, only $NAMES." })
                    addAll(listOfNotNull(array(table[CALLS], CALLS, "withText")))
                    addAll(listOfNotNull(array(table[PRESENT], PRESENT, "toBeVisible")))
                    addAll(patterns(table[CALLS]))
                    addAll(listOfNotNull(reason(table)))
                }
            }
        }

    private fun array(
        value: Any?,
        key: String,
        example: String
    ): String? =
        "[tests.searches] $key is no array of strings, as in $key = [\"$example\"].".takeUnless {
            value == null || (value is List<*> && value.all { it is String })
        }

    private fun patterns(value: Any?): List<String> =
        (value as? List<*>).orEmpty().filterIsInstance<String>().mapNotNull { pattern ->
            runCatching { Regex(pattern) }.exceptionOrNull()?.let {
                "[tests.searches] $CALLS holds '$pattern', which is no regular expression."
            }
        }

    private fun reason(table: Map<*, *>): String? {
        val reason = table[REASON]
        val searches = listOf(CALLS, PRESENT).any { (table[it] as? List<*>).orEmpty().isNotEmpty() }
        return when {
            reason != null && reason !is String -> {
                "[tests.searches] reason is no string, as in reason = \"...\"."
            }

            searches && !Decisions.reasoned(reason.orEmpty()) -> {
                "[tests.searches] names searches without a reason of at least two words. Add reason = \"...\"."
            }

            else -> {
                null
            }
        }
    }
}
