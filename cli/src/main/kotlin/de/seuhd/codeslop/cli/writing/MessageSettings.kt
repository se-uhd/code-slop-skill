package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Glob

/**
 * The settings of `[messages]` of `code-slop.toml`. [languages] are the languages whose messages `check-messages`
 * reads, and [calls] and [commands] join those of the comment profiles. The values of the [variables] are messages,
 * such as a table of messages by name, and so are the string literals of the [files]. A key that the table does not
 * know, a value of the wrong type, and a pattern that is no regular expression are [problems].
 */
data class MessageSettings(
    val languages: List<String>?,
    val calls: List<Regex>,
    val commands: Set<String>,
    val problems: List<String>,
    val variables: List<Regex> = emptyList(),
    val files: List<Glob> = emptyList()
) {
    companion object {
        /** The settings of a configuration without the table. */
        val NONE = MessageSettings(null, emptyList(), emptySet(), emptyList())

        private const val TABLE = "messages"
        private const val LANGUAGES = "languages"
        private const val CALLS = "calls"
        private const val COMMANDS = "commands"
        private const val VARIABLES = "variables"
        private const val FILES = "files"
        private val EXAMPLES =
            mapOf(
                LANGUAGES to "shell",
                CALLS to "Violation",
                COMMANDS to "log",
                VARIABLES to "MESSAGES",
                FILES to "src/texts.ts"
            )
        private val NAMES = EXAMPLES.keys.joinToString(", ")

        /** The settings of `[messages]` of [config], without the values that have a problem. */
        fun of(config: Config): MessageSettings =
            when (val table = config.value(TABLE)) {
                null -> NONE
                !is Map<*, *> -> NONE.copy(problems = listOf("[messages] is no table."))
                else -> of(table)
            }

        private fun of(table: Map<*, *>): MessageSettings {
            val patterns =
                listOf(CALLS, VARIABLES).associateWith { key ->
                    strings(table[key]).map { it to runCatching { Regex(it) }.getOrNull() }
                }
            return MessageSettings(
                languages = table[LANGUAGES]?.let(::strings),
                calls = patterns.getValue(CALLS).mapNotNull { it.second },
                commands = strings(table[COMMANDS]).toSet(),
                variables = patterns.getValue(VARIABLES).mapNotNull { it.second },
                files = strings(table[FILES]).map(::Glob),
                problems =
                    buildList {
                        addAll((table.keys - EXAMPLES.keys).map { "[messages] has no setting $it, only $NAMES." })
                        addAll(EXAMPLES.mapNotNull { (key, example) -> type(table[key], key, example) })
                        patterns.forEach { (key, values) ->
                            values.filter { it.second == null }.forEach { (pattern, _) ->
                                add("[messages] $key holds '$pattern', which is no regular expression.")
                            }
                        }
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
