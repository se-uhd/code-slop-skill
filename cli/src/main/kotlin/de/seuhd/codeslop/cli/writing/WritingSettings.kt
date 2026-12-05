package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config

/**
 * The types of the settings of `[writing]`. A key that the table does not know, a value of the wrong type, and a
 * `max-sentence-words` above the maximum of the rule without a reason are problems. Each of them would turn a check
 * off or loosen it without a word in the configuration.
 */
object WritingSettings {
    /** The words of a sentence of `max-sentence-words`, as a number or as `{ words = <n>, reason = "<reason>" }`. */
    fun maxSentenceWords(table: Config): Int? =
        if (table.value(MAX_WORDS) is Map<*, *>) table.table(MAX_WORDS).int("words") else table.int(MAX_WORDS)

    /** The problems of the types of [table], with [max] as the maximum of a sentence that needs no reason. */
    fun problems(
        table: Config,
        max: Int
    ): List<String> =
        buildList {
            addAll((table.values.keys - KEYS).map { "[writing] has no setting $it, only ${KEYS.joinToString(", ")}." })
            addAll(
                listOfNotNull(
                    "[writing] kinds is no array of strings, as in kinds = [\"comment\"].".takeUnless {
                        table.value("kinds").let { kinds ->
                            kinds == null ||
                                (kinds is List<*> && kinds.all { it is String })
                        }
                    },
                    "[writing] exclude is no array of tables.".takeUnless {
                        table.value("exclude").let { it == null || it is List<*> }
                    },
                    "[writing] conventions is no array of rule keys, as in conventions = [\"sentence-case-headings\"]."
                        .takeUnless {
                            table.value("conventions").let { ids ->
                                ids == null || (ids is List<*> && ids.all { it is String })
                            }
                        },
                    maxWords(table.value(MAX_WORDS), max)
                )
            )
            addAll(rules(table))
        }

    private fun maxWords(
        value: Any?,
        max: Int
    ): String? {
        val words = (value as? Long) ?: ((value as? Map<*, *>)?.get("words") as? Long)
        val reason = ((value as? Map<*, *>)?.get("reason") as? String).orEmpty().split(SPACE).count { it.isNotEmpty() }
        return when {
            value == null -> {
                null
            }

            words == null || words < 1 -> {
                "[writing] $MAX_WORDS is no number of words, as in $MAX_WORDS = 30."
            }

            value is Map<*, *> && reason < MIN_REASON_WORDS -> {
                "[writing] $MAX_WORDS needs a reason of at least two words."
            }

            value is Long && words > max -> {
                "[writing] $MAX_WORDS loosens the maximum of $max words and needs a reason, as in " +
                    "$MAX_WORDS = { words = $words, reason = \"<reason>\" }."
            }

            else -> {
                null
            }
        }
    }

    private fun rules(table: Config): List<String> {
        val rules = table.value("rules") ?: emptyMap<String, Any?>()
        if (rules !is Map<*, *>) return listOf("[writing] rules is no table of rules.")
        return rules.flatMap { (id, settings) ->
            val enabled = (settings as? Map<*, *>)?.get("enabled")
            listOfNotNull(
                "[writing.rules.$id] is no table.".takeIf { settings !is Map<*, *> },
                "[writing.rules.$id] enabled is no boolean.".takeIf { enabled != null && enabled !is Boolean }
            )
        }
    }

    private const val MAX_WORDS = "max-sentence-words"
    private const val MIN_REASON_WORDS = 2
    private val SPACE = Regex("""\s+""")
    private val KEYS = listOf("kinds", "exclude", MAX_WORDS, "conventions", "rules")
}
