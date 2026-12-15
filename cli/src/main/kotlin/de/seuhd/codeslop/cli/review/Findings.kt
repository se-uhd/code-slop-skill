package de.seuhd.codeslop.cli.review

/**
 * A place that a finding names: a file, and its first and last line, or no lines for the whole file. A review record
 * stores it in the form that [toString] gives, `path`, `path:start`, or `path:start-end`, and [stored] reads that form.
 */
data class Place(
    val path: String,
    val start: Int? = null,
    val end: Int? = start
) {
    override fun toString(): String =
        when {
            start == null -> path
            end == null || end == start -> "$path:$start"
            else -> "$path:$start-$end"
        }

    companion object {
        /** The place that [toString] wrote as [text], so that its [toString] gives [text] again. */
        fun stored(text: String): Place {
            val match = STORED.matchEntire(text)
            val place =
                match?.let {
                    val start = it.groupValues[2].toInt()
                    Place(it.groupValues[1], start, it.groupValues[3].toIntOrNull() ?: start)
                }
            return place?.takeIf { it.toString() == text } ?: Place(text)
        }

        /**
         * The places in the line `Files:` of a report, such as `` `a.kt:12`, `b/c.sh:3-5`, `Makefile:7`, and `d.md` ``.
         * A word in a code span is a path. A word outside a code span is a path only with a line number, a dot, or a
         * slash. [stored] reads the places of a review record, because this parser drops a stored path such as `loads`.
         */
        fun parse(text: String): List<Place> =
            SPAN.findAll(text).flatMap { places(it.groupValues[1], true) }.toList() +
                places(SPAN.replace(text, " "), false)

        private fun places(
            text: String,
            span: Boolean
        ): List<Place> =
            PLACE
                .findAll(text)
                .mapNotNull { match ->
                    val path = match.groupValues[1].trimEnd('.')
                    val start = match.groupValues[2].toIntOrNull()
                    val end = match.groupValues[3].toIntOrNull() ?: start
                    Place(path, start, end).takeIf { span || start != null || '.' in path || '/' in path }
                }.toList()

        private val STORED = Regex("""(.*):(\d{1,9})(?:-(\d{1,9}))?""", RegexOption.DOT_MATCHES_ALL)
        private val SPAN = Regex("""`([^`]+)`""")
        private val PLACE = Regex("""([A-Za-z0-9_@+~.][A-Za-z0-9_@+~./-]*)(?::(\d+)(?:-(\d+))?)?""")
    }
}

/**
 * A finding in a review report: its ID `F<n>`, title, severity, places, and state, and the [ids] that the reviewers
 * gave it, such as `robustness-1`, which the disprovers judged.
 */
data class Finding(
    val id: String,
    val title: String,
    val severity: String,
    val places: List<Place>,
    val state: String,
    val ids: List<String> = emptyList()
)

/**
 * The findings of a review report: the headings `### F<n>. <title>` in its section 3, each followed by the lines
 * `Severity:`, `Files:`, and `Status:`, and the reviewer IDs in the line `Areas:`. Headings and lines in a fenced code
 * block, such as quoted output, do not count. Sections 6 and 8 do not hold findings. [problems] names each finding that
 * lacks a line or has a value that this format does not define.
 */
class ReportFindings private constructor(
    val findings: List<Finding>,
    val problems: List<String>
) {
    companion object {
        val SEVERITIES = listOf("critical", "major", "minor")
        const val OPEN = "open"
        const val CLOSED = "closed"
        const val CLOSED_IN_PART = "closed in part"
        const val ACCEPTED = "accepted"
        val STATES = listOf(OPEN, CLOSED, CLOSED_IN_PART, ACCEPTED)

        /** The findings in section 3 of the report [markdown]. */
        fun ofReport(markdown: String): ReportFindings {
            val section =
                SECTION_3.find(withoutFences(markdown)) ?: return ReportFindings(emptyList(), listOf(NO_SECTION))
            return of(section.groupValues[1])
        }

        /** The findings of [markdown], such as the result of a verification pass, in any section. */
        fun of(markdown: String): ReportFindings {
            val findings = mutableListOf<Finding>()
            val problems = mutableListOf<String>()
            val text = withoutFences(markdown)
            HEADING.findAll(text).forEach { heading ->
                val id = heading.groupValues[1]
                val body =
                    text
                        .substring(heading.range.last + 1)
                        .let { rest -> rest.substring(0, end(rest)) }
                        .replace(CONTINUATION, " ")
                val fields = linkedMapOf<String, String>()
                FIELD
                    .findAll(
                        body
                    ).forEach { fields.putIfAbsent(it.groupValues[1].lowercase(), it.groupValues[2].trim()) }
                val severity = fields["severity"]?.lowercase()?.trimEnd('.')
                val state = fields["status"]?.lowercase()?.trimEnd('.')
                val places = fields["files"]?.let(Place::parse).orEmpty()
                val missing =
                    listOfNotNull(
                        "Severity".takeIf { severity == null },
                        "Files".takeIf { fields["files"] == null },
                        "Status".takeIf { state == null }
                    )
                when {
                    missing.isNotEmpty() -> {
                        problems += "$id has no line ${missing.joinToString(" and no line ")}"
                    }

                    places.isEmpty() -> {
                        problems += "$id does not name a file in its Files line: ${fields["files"]}"
                    }

                    severity !in SEVERITIES -> {
                        problems += "$id has the severity \"$severity\", not one of ${SEVERITIES.joinToString()}"
                    }

                    state !in STATES -> {
                        problems += "$id has the status \"$state\", not one of ${STATES.joinToString()}"
                    }

                    findings.any { it.id == id } -> {
                        problems += "$id is the ID of two findings"
                    }

                    else -> {
                        val ids = fields["areas"]?.let { line -> IDS.findAll(line).map { it.value }.toList() }.orEmpty()
                        findings += Finding(id, heading.groupValues[2].trim(), severity!!, places, state!!, ids)
                    }
                }
            }
            return ReportFindings(findings, problems)
        }

        private fun end(rest: String): Int = NEXT_HEADING.find(rest)?.range?.first ?: rest.length

        private fun withoutFences(markdown: String): String {
            var fence: String? = null
            return markdown.lines().joinToString("\n") { line ->
                val marker = FENCE.find(line)?.groupValues?.get(1)
                val open = fence
                when {
                    open == null && marker != null -> "".also { fence = marker }
                    open != null && marker != null && closes(line, marker, open) -> "".also { fence = null }
                    open != null -> ""
                    else -> line
                }
            }
        }

        private fun closes(
            line: String,
            marker: String,
            open: String
        ): Boolean = marker[0] == open[0] && marker.length >= open.length && line.trim() == marker

        private const val NO_SECTION = "the report has no section 3 with the findings"
        private val SECTION_3 = Regex("""(?ms)^##\s+3\.?\s[^\n]*\n(.*?)(?=^##\s|\z)""")
        private val HEADING = Regex("""(?m)^###\s+(F\d+)\.\s+(.+)$""")
        private val NEXT_HEADING = Regex("""(?m)^#{1,3}\s""")
        private val CONTINUATION = Regex("""\n[ \t]{2,}(?![-*+]\s)""")
        private val FENCE = Regex("""^\s*(`{3,}|~{3,})""")
        private val IDS = Regex("""\b[a-z][a-z0-9]*(?:-[a-z0-9]+)*-\d+\b""")
        private val FIELD = Regex("""(?m)^[\s>*+-]*(?:\*\*)?(Severity|Files|Status|Areas)(?:\*\*)?:(?:\*\*)?\s*(.+)$""")
    }
}
