package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.config.Config

/**
 * The queries that a repository adds in `[tests.queries]` of `code-slop.toml`, such as a test helper that finds the
 * posts with a given text. The table takes the keys `calls` and `present`, as `[queries]` in a profile does, and a
 * `reason`, because a query removes findings. A value of the wrong type, an invalid regular expression, or a query
 * without a reason fails the scan, and [de.seuhd.codeslop.cli.config.ConfigKeys] names a key that no reader takes.
 */
object QuerySettings {
    /** The path of the table in the configuration. */
    const val TABLE = "tests.queries"

    /** The key for the name patterns of the queries. */
    const val CALLS = "calls"

    /** The key for the matchers that pass when a query finds its text. */
    const val PRESENT = "present"

    private const val REASON = "reason"

    /** The queries of [config] for every test file, or none when the table has a problem. */
    fun of(config: Config): Profile.Queries =
        if (problems(config).isEmpty()) Profile.Queries.of(config.table(TABLE)) else Profile.Queries.NONE

    /**
     * The decision of [config] to read queries, such as `reads the queries withText of [tests.queries]`, with its
     * reason, or null for a table without queries or with a problem.
     */
    fun decision(config: Config): Pair<String, String>? {
        val table = config.table(TABLE)
        val calls = table.strings(CALLS).orEmpty()
        val present = table.strings(PRESENT).orEmpty()
        val read =
            listOfNotNull(
                "the queries ${calls.joinToString(", ")}".takeIf { calls.isNotEmpty() },
                "the matchers ${present.joinToString(", ")}".takeIf { present.isNotEmpty() }
            )
        val reason = table.string(REASON)?.trim().orEmpty()
        val decision = "reads ${read.joinToString(" and ")} of [tests.queries]"
        return (decision to reason).takeUnless { read.isEmpty() || problems(config).isNotEmpty() }
    }

    /** The problems of the table `[tests.queries]` of [config], each without a place. */
    fun problems(config: Config): List<Issue> =
        when (val table = config.value(TABLE)) {
            null -> {
                emptyList()
            }

            !is Map<*, *> -> {
                listOf(invalid("[tests.queries] is not a table."))
            }

            else -> {
                buildList {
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
    ): Issue? =
        invalid("[tests.queries] $key is not an array of strings, as in $key = [\"$example\"].").takeUnless {
            value == null || (value is List<*> && value.all { it is String })
        }

    private fun patterns(value: Any?): List<Issue> =
        (value as? List<*>).orEmpty().filterIsInstance<String>().mapNotNull { pattern ->
            runCatching { Regex(pattern) }.exceptionOrNull()?.let {
                invalid("[tests.queries] $CALLS holds '$pattern', which is not a valid regular expression.")
            }
        }

    private fun invalid(message: String): Issue = Issue("", null, message, kind = Scanner.INVALID_SETTING)

    private fun reason(table: Map<*, *>): Issue? {
        val reason = table[REASON]
        val searches = listOf(CALLS, PRESENT).any { (table[it] as? List<*>).orEmpty().isNotEmpty() }
        return when {
            reason != null && reason !is String -> {
                invalid("[tests.queries] reason is not a string, as in reason = \"...\".")
            }

            searches && !Reasons.given(reason) -> {
                Issue(
                    "",
                    null,
                    "[tests.queries] lists queries without a reason. Add reason = \"...\".",
                    kind = Decisions.WITHOUT_REASON
                )
            }

            else -> {
                null
            }
        }
    }
}
