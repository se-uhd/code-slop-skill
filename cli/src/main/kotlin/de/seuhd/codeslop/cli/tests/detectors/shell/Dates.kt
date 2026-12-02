package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands

internal object Dates {
    private val UTC_OPTIONS = setOf("-u", "--utc", "--universal")
    private val UTC_ZONE = Regex("""TZ=(?:Etc/)?(?:UTC|GMT)0?""")
    private const val CALENDAR = """\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?)?"""
    private val DATE = Regex(CALENDAR)
    private val OFFSET = Regex("""$CALENDAR\s*(?:Z|UTC|GMT|[+-]\d{2}:?\d{2})""")
    private val SECONDS = Regex("""(?:[^%]|%[s%])*""")
    private val LOCALE = Regex("""%[-_0^#]*\d*[EO]?[aAbBchpPrxX]""")

    /**
     * Whether the call [command] of `date` reads the clock or the time zone. It reads no clock when `-d` gives
     * `@<seconds>`, a time with an offset, or a date that `-u` reads in UTC. Its format then has to print the instant
     * in UTC or as `+%s`, without the names of the locale.
     */
    fun uncontrolled(command: ShellCommands.Command): Boolean {
        val words = command.arguments.map { it.replace("\"", "").replace("'", "") }
        val assignments = command.words.take(command.words.size - command.arguments.size - 1)
        val utc = words.any { it in UTC_OPTIONS } || assignments.any { UTC_ZONE.matches(it.replace("\"", "")) }
        val date = date(words)
        val format = words.lastOrNull { it.startsWith("+") }?.removePrefix("+")
        val instant =
            date != null && (date.startsWith("@") || OFFSET.matches(date) || (utc && DATE.matches(date)))
        val printed = format != null && !LOCALE.containsMatchIn(format) && (utc || SECONDS.matches(format))
        return !instant || !printed
    }

    private fun date(words: List<String>): String? =
        words.withIndex().firstNotNullOfOrNull { (index, word) ->
            when {
                word == "-d" || word == "--date" -> words.getOrNull(index + 1)
                word.startsWith("--date=") -> word.removePrefix("--date=")
                word.startsWith("-d") -> word.removePrefix("-d")
                else -> null
            }
        }
}
