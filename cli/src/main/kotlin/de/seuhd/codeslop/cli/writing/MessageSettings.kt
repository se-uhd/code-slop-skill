package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config

/**
 * The settings of `[messages]` of `code-slop.toml`: the [languages] whose messages `check-messages` reads, and the
 * [calls] and the [commands] that a repository adds to those of the comment profiles. Such a command is a function of
 * a shell script that prints a message. A key that the table does not know, a value of the wrong type, and a pattern
 * that is no regular expression are [problems], which fail the check.
 */
data class MessageSettings(
    val languages: List<String>?,
    val calls: List<Regex>,
    val commands: Set<String>,
    val problems: List<String>
) {
    companion object {
        /** The settings of a configuration without the table. */
        val NONE = MessageSettings(null, emptyList(), emptySet(), emptyList())

        private const val TABLE = "messages"
        private const val LANGUAGES = "languages"
        private const val CALLS = "calls"
        private const val COMMANDS = "commands"
        private val EXAMPLES = mapOf(LANGUAGES to "shell", CALLS to "Violation", COMMANDS to "log")
        private val NAMES = EXAMPLES.keys.joinToString(", ")

        /** The settings of `[messages]` of [config], without the values that have a problem. */
        fun of(config: Config): MessageSettings =
            when (val table = config.value(TABLE)) {
                null -> NONE
                !is Map<*, *> -> NONE.copy(problems = listOf("[messages] is no table."))
                else -> of(table)
            }

        private fun of(table: Map<*, *>): MessageSettings {
            val patterns = strings(table[CALLS]).map { it to runCatching { Regex(it) }.getOrNull() }
            return MessageSettings(
                languages = table[LANGUAGES]?.let(::strings),
                calls = patterns.mapNotNull { it.second },
                commands = strings(table[COMMANDS]).toSet(),
                problems =
                    buildList {
                        addAll((table.keys - EXAMPLES.keys).map { "[messages] has no setting $it, only $NAMES." })
                        addAll(EXAMPLES.mapNotNull { (key, example) -> type(table[key], key, example) })
                        addAll(
                            patterns.filter { it.second == null }.map { (pattern, _) ->
                                "[messages] $CALLS holds '$pattern', which is no regular expression."
                            }
                        )
                    }
            )
        }

        private fun strings(value: Any?): List<String> =
            (value as? List<*>)?.takeIf { list -> list.all { it is String } }?.map { it as String }.orEmpty()

        private fun type(
            value: Any?,
            key: String,
            example: String
        ): String? =
            "[messages] $key is no array of strings, as in $key = [\"$example\"].".takeUnless {
                value == null || (value is List<*> && value.all { it is String })
            }
    }
}
