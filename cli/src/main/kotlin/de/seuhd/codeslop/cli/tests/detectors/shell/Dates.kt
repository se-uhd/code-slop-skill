package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.ShellHeads

internal object Dates {
    /** The call of `date` that [command] runs, also behind a wrapper, with the assignments before it, or null. */
    fun called(command: ShellCommands.Command): ShellCommands.Command? {
        val unwrapped = command.running
        if (unwrapped.firstOrNull()?.substringAfterLast('/') != "date") return null
        val before = command.words.dropLast(unwrapped.size)
        return command.copy(words = before.filter(ShellHeads.ASSIGNMENT::matches) + unwrapped, spans = emptyList())
    }

    private val UTC_OPTIONS = setOf("-u", "--utc", "--universal")
    private val UTC_ZONE = Regex("""TZ=(?:Etc/)?(?:UTC|GMT)0?""")
    private const val CALENDAR = """\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?)?"""
    private val DATE = Regex(CALENDAR)
    private val OFFSET = Regex("""$CALENDAR\s*(?:Z|UTC|GMT|[+-]\d{2}:?\d{2})""")
    private val SECONDS = Regex("""(?:[^%]|%[s%])*""")
    private val LOCALE = Regex("""%[-_0^#]*\d*[EO]?[aAbBchpPrxX]""")

    /**
     * Whether the `date` call [command] reads the clock or depends on the time zone. It does not read the clock when
     * `-d` gives `@<seconds>`, a time with an offset, or a date that `-u` reads in UTC. The format must then print the
     * instant in UTC or as `+%s`, without locale names such as `%a` or `%b`.
     */
    fun uncontrolled(command: ShellCommands.Command): Boolean {
        val words = command.arguments.map { it.replace("\"", "").replace("'", "") }
        val environment = command.words.takeWhile { it != command.name }
        val utc = words.any { it in UTC_OPTIONS } || environment.any { UTC_ZONE.matches(it.replace("\"", "")) }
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
