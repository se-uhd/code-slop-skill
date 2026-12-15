package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Glob

/**
 * The settings in the `[messages]` table of `code-slop.toml`. `check-messages` reads the messages in the [languages],
 * and [calls] and [commands] add to the calls and commands of the comment profiles. The values of the [variables], such
 * as a table of messages by name, are messages, and so are the string literals in the [files]. [problems] names each
 * unknown key, each value of the wrong type, and each pattern that is not a regular expression.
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

        /** The settings in the `[messages]` table of [config], without the values that have a problem. */
        fun of(config: Config): MessageSettings =
            when (val table = config.value(TABLE)) {
                null -> NONE
                !is Map<*, *> -> NONE.copy(problems = listOf("[messages] is not a table."))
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
                        addAll((table.keys - EXAMPLES.keys).map { "[messages] takes only $NAMES, not $it." })
                        addAll(EXAMPLES.mapNotNull { (key, example) -> type(table[key], key, example) })
                        patterns.forEach { (key, values) ->
                            values.filter { it.second == null }.forEach { (pattern, _) ->
                                add("[messages] $key holds '$pattern', which is not a regular expression.")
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
            "[messages] $key must be an array of strings, as in $key = [\"$example\"].".takeUnless {
                value == null || (value is List<*> && value.all { it is String })
            }
    }
}
