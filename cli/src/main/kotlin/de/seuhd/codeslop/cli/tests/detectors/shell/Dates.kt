package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.shell.ShellCommand

internal object Dates {
    private val UTC_OPTIONS = setOf("-u", "--utc", "--universal")
    private val UTC_ZONE = Regex("""TZ=(?:Etc/)?(?:UTC|GMT)0?""")
    private const val CALENDAR = """\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?)?"""
    private val DATE = Regex(CALENDAR)
    private val OFFSET = Regex("""$CALENDAR\s*(?:Z|UTC|GMT|[+-]\d{2}:?\d{2})""")
    private val SECONDS = Regex("""(?:[^%]|%[s%])*""")
    private val LOCALE = Regex("""%[-_0^#]*\d*[EO]?[aAbBchpPrxX]""")

    /**
     * Whether the `date` call [command] reads the clock or depends on the time zone. It does not read the clock when
     * `-d` gives `@<seconds>`, a time with an offset, or a date that `-u` or `TZ=UTC` reads in UTC. The format must
     * then print the instant in UTC or as `+%s`, without locale names such as `%a` or `%b`.
     */
    fun uncontrolled(command: ShellCommand): Boolean {
        val words = command.arguments.map { it.value ?: it.unquoted }
        val utc = words.any { it in UTC_OPTIONS } || command.assigns.any { it.value?.let(UTC_ZONE::matches) == true }
        val date = date(words)
        val format = words.lastOrNull { it.startsWith("+") }?.removePrefix("+")
        val instant = date != null && (date.startsWith("@") || OFFSET.matches(date) || (utc && DATE.matches(date)))
        val printed = format != null && !LOCALE.containsMatchIn(format) && (utc || SECONDS.matches(format))
        return !instant || !printed
    }

    private fun date(words: List<String>): String? =
        words.withIndex().firstNotNullOfOrNull { [index, word] ->
            when {
                word == "-d" || word == "--date" -> words.getOrNull(index + 1)
                word.startsWith("--date=") -> word.removePrefix("--date=")
                word.startsWith("-d") -> word.removePrefix("-d")
                else -> null
            }
        }
}
