package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.util.CommonMark
import de.seuhd.codeslop.cli.util.CommonMark.children
import de.seuhd.codeslop.cli.util.CommonMark.descendants
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SourceSpan

/**
 * A place that a finding names: a file, and its first and last line, or no lines for the whole file. A review record
 * stores it in the form that [toString] gives, `path`, `path:start`, or `path:start-end`, and [stored] reads that form.
 */
data class Place(
    private val path: String,
    private val start: Int? = null,
    private val end: Int? = start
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

/** A finding in a review report: its ID `I<n>`, title, severity, places, and status. */
data class ReportIssue(
    val id: String,
    val title: String,
    val severity: String,
    val places: List<Place>,
    val state: String
)

/**
 * The findings of a review report: the headings `### I<n>. <title>` in its section 3, each followed by the lines
 * `Severity:`, `Files:`, and `Status:`. commonmark-java decides the headings, the lists, and the code blocks (ADR 030).
 * [problems] names each other heading in section 3, each field line outside a finding, each second line of a field in
 * one finding, each finding that lacks a line or has an unknown value, and each code fence that no line closes.
 */
class ReportIssues private constructor(
    val issues: List<ReportIssue>,
    /** Each problem with its line in the report, if it has one, and the kind of its row, such as `incomplete-issue`. */
    val problems: List<Issue>
) {
    companion object {
        val SEVERITIES = listOf("critical", "major", "minor")
        const val OPEN = "open"
        const val CLOSED = "closed"
        const val CLOSED_IN_PART = "closed in part"
        const val ACCEPTED = "accepted"
        val STATES = listOf(OPEN, CLOSED, CLOSED_IN_PART, ACCEPTED)

        /** The findings in section 3 of the report [markdown], which ends at the heading `## 4.`. */
        fun ofReport(markdown: String): ReportIssues {
            val lines = markdown.lines()
            val report = Report(lines)
            val document = CommonMark.parse(markdown)
            val fences =
                descendants(document)
                    .filterIsInstance<FencedCodeBlock>()
                    .filter { it.closingFenceLength == null }
                    .map { problem(UNCLOSED_FENCE, line(it), "the code fence has no closing fence") }
                    .toList()
            val blocks = children(document)
            val start = blocks.indexOfFirst { report.section(it, "3") }
            if (start < 0) {
                val hidden =
                    descendants(document)
                        .filterIsInstance<HtmlBlock>()
                        .flatMap { html(lines, it) }
                        .toList()
                val rows = (fences + hidden).sortedBy { it.line }
                return ReportIssues(emptyList(), listOf(problem(WITHOUT_ISSUES, null, NO_SECTION)) + rows)
            }
            val rest = blocks.drop(start + 1)
            val ends = rest.withIndex().filter { report.section(it.value, "4") }.map { it.index }
            val end = ends.firstOrNull() ?: rest.size
            val parsed = report.issues(rest.take(end))
            val again =
                ends.drop(1).map {
                    val text = "${report.quote(rest[it])} repeats the heading of line ${line(rest[end])}"
                    problem(STRAY_HEADING, line(rest[it]), text)
                }
            return ReportIssues(parsed.issues, listOf(parsed.problems, again, fences).flatten().sortedBy { it.line })
        }

        private fun problem(
            kind: String,
            line: Int?,
            message: String
        ): Issue = Issue("", line, message, kind = kind)

        private fun line(node: Node): Int = node.sourceSpans.first().lineIndex + 1

        private class Field(
            val name: String,
            val value: String,
            val line: Int
        )

        private class Report(
            private val lines: List<String>
        ) {
            private val issues = mutableListOf<ReportIssue>()
            private val problems = mutableListOf<Issue>()

            fun section(
                node: Node,
                number: String
            ): Boolean =
                node is Heading && node.level == 2 && SECTION.matchEntire(text(node))?.groupValues?.get(1) == number

            fun quote(node: Node): String = "the heading \"${lines[line(node) - 1].trim()}\""

            fun issues(blocks: List<Node>): ReportIssues {
                val groups = mutableListOf<Pair<Heading?, MutableList<Node>>>(null to mutableListOf())
                blocks.forEach { if (it is Heading) groups += it to mutableListOf() else groups.last().second += it }
                groups.forEach { [heading, body] ->
                    val fields = body.flatMap(::fields)
                    val match = heading?.takeIf { it.level == ISSUE_LEVEL }?.let { ISSUE.matchEntire(text(it)) }
                    if (heading != null && match != null) {
                        read(match, line(heading), fields)
                    } else {
                        problems += listOfNotNull(heading?.let(::stray)) + fields.map { outside(it.line, it.name) }
                    }
                }
                return ReportIssues(issues, problems)
            }

            private fun stray(heading: Heading): Issue =
                problem(STRAY_HEADING, line(heading), "${quote(heading)} is not of the form $FORM")

            private fun text(heading: Heading): String {
                val spans = children(heading).flatMap { it.sourceSpans }
                val first = spans.firstOrNull() ?: return ""
                val last = spans.last { it.lineIndex == first.lineIndex }
                return lines[first.lineIndex].substring(first.columnIndex, last.columnIndex + last.length)
            }

            private fun fields(node: Node): List<Field> =
                when (node) {
                    is Paragraph -> {
                        joined(node).mapNotNull { [line, text] ->
                            field(text)?.let { [name, value] ->
                                Field(name, value.trim().ifEmpty { below(node, line) }, line)
                            }
                        }
                    }

                    is Heading -> {
                        problems += stray(node)
                        emptyList()
                    }

                    is HtmlBlock -> {
                        problems += html(lines, node)
                        emptyList()
                    }

                    else -> {
                        children(node).flatMap(::fields)
                    }
                }

            private fun below(
                paragraph: Paragraph,
                line: Int
            ): String {
                val spans = (paragraph.parent as? ListItem)?.sourceSpans.orEmpty()
                return spans.filter { it.lineIndex >= line }.joinToString(" ") { source(lines, it).trim() }
            }

            private fun joined(paragraph: Paragraph): List<Pair<Int, String>> {
                val joined = mutableListOf<Pair<Int, String>>()
                texts(lines, paragraph).forEach { [line, texts] ->
                    val named = texts.firstOrNull { field(it) != null }
                    val text = named ?: texts.first()
                    if (joined.isNotEmpty() && named == null && CONTINUATION.containsMatchIn(lines[line - 1])) {
                        joined[joined.lastIndex] = joined.last().let { it.first to "${it.second} ${text.trim()}" }
                    } else {
                        joined += line to text
                    }
                }
                return joined
            }

            private fun read(
                heading: MatchResult,
                line: Int,
                fields: List<Field>
            ) {
                val id = heading.groupValues[1]
                val named = fields.groupBy { it.name }
                val repeated = named.values.flatMap { it.drop(1) }
                val wrong = wrong(id, line, named.mapValues { it.value.first() })
                when {
                    repeated.isNotEmpty() -> {
                        problems += repeated.map { problem(REPEATED, it.line, "$id has a second line ${it.name}:") }
                    }

                    wrong != null -> {
                        problems += wrong
                    }

                    else -> {
                        val field = { name: String -> named.getValue(name).first() }
                        val title = heading.groupValues[2].trim()
                        val places = Place.parse(field(FILES).value)
                        issues += ReportIssue(id, title, value(field(SEVERITY)), places, value(field(STATUS)))
                    }
                }
            }

            private fun wrong(
                id: String,
                line: Int,
                fields: Map<String, Field>
            ): Issue? {
                val missing = listOf(SEVERITY, FILES, STATUS).filter { it !in fields }
                val absent = "$id has no line ${missing.joinToString(" and no line ")}"
                if (missing.isNotEmpty()) return problem(INCOMPLETE, line, absent)
                val files = fields.getValue(FILES)
                val severity = fields.getValue(SEVERITY)
                val status = fields.getValue(STATUS)
                return when {
                    Place.parse(files.value).isEmpty() -> {
                        problem(INCOMPLETE, files.line, "$id does not name a file in its Files line: ${files.value}")
                    }

                    value(severity) !in SEVERITIES -> {
                        val known = SEVERITIES.joinToString()
                        val text = "$id has the severity \"${value(severity)}\", not one of $known"
                        problem(UNKNOWN_SEVERITY, severity.line, text)
                    }

                    value(status) !in STATES -> {
                        val text = "$id has the status \"${value(status)}\", not one of ${STATES.joinToString()}"
                        problem(UNKNOWN_STATUS, status.line, text)
                    }

                    issues.any { it.id == id } -> {
                        problem(DUPLICATE_ID, line, "$id is the ID of two findings")
                    }

                    else -> {
                        null
                    }
                }
            }
        }

        private fun source(
            lines: List<String>,
            span: SourceSpan
        ): String =
            lines[span.lineIndex]
                .substring(span.columnIndex, span.columnIndex + span.length)
                .replace(ESCAPE, "$1$2")

        private fun texts(
            lines: List<String>,
            block: Node
        ): List<Pair<Int, List<String>>> {
            val sources = block.sourceSpans.map { source(lines, it) }
            val text = sources.joinToString("\n")
            val joined =
                SPREAD.replace(text) { field ->
                    val [name, markup, value] = field.destructured
                    if ('\n' in markup) "$name:$value${breaks(markup)}" else field.value
                }
            val bare =
                SPAN_OR_TAG.replace(joined) { part ->
                    if (part.value.startsWith("`")) part.value else breaks(part.value).ifEmpty { part.value }
                }
            return block.sourceSpans.map { it.lineIndex + 1 }.zip(bare.lines().zip(sources, ::listOf))
        }

        private fun breaks(text: String): String = text.filter { it == '\n' }

        private fun html(
            lines: List<String>,
            block: HtmlBlock
        ): List<Issue> =
            texts(lines, block).mapNotNull { [line, texts] -> texts.firstNotNullOfOrNull { html(line, it) } }

        private fun field(line: String): List<String>? =
            (FIELD.matchEntire(line) ?: SPAN_FIELD.matchEntire(line))?.groupValues?.takeLast(2)

        private fun value(field: Field): String = field.value.lowercase().trim('.', '*', '_')

        private fun outside(
            line: Int,
            name: String
        ): Issue = problem(STRAY_FIELD, line, "the line $name: belongs to no finding $FORM")

        private fun html(
            line: Int,
            text: String
        ): Issue? {
            val field = HTML_FIELD.find(text)
            return when {
                HEADING_LINE.containsMatchIn(text) -> {
                    problem(STRAY_HEADING, line, "the heading line \"${text.trim()}\" of an HTML block is no finding")
                }

                field != null -> {
                    outside(line, field.groupValues[1])
                }

                else -> {
                    null
                }
            }
        }

        private const val NO_SECTION = "the report has no section 3 with the findings"
        private const val WITHOUT_ISSUES = "report-without-issues"
        private const val INCOMPLETE = "incomplete-issue"
        private const val UNKNOWN_SEVERITY = "unknown-severity"
        private const val UNKNOWN_STATUS = "unknown-status"
        private const val DUPLICATE_ID = "duplicate-issue-id"
        private const val REPEATED = "duplicate-issue-field"
        private const val STRAY_FIELD = "field-outside-issue"
        private const val STRAY_HEADING = "unrecognized-issue-heading"
        private const val UNCLOSED_FENCE = "unclosed-fence"
        private const val FORM = "### I<n>. <title>"
        private const val SEVERITY = "Severity"
        private const val FILES = "Files"
        private const val STATUS = "Status"
        private const val ISSUE_LEVEL = 3
        private val SECTION = Regex("""(\d+)\.?(?:\s.*)?""")
        private val ISSUE = Regex("""(I\d+)\.[ \t]+(.+)""")
        private val HEADING_LINE = Regex("""^ {0,3}#{1,6}(?:[ \t]|$)""")
        private val CONTINUATION = Regex("""^[ \t]{2,}""")
        private val ESCAPE = Regex("""(`[^`]*`)|\\(\p{Punct})""")
        private const val VALUE = """(?:"[^"]*"|'[^']*'|[^\s"'=<>`]++)"""
        private const val ATTRIBUTE = """\s++[a-zA-Z_:][\w.:-]*+(?:\s*+=\s*+$VALUE)?+"""
        private const val TAG = """<(?:!--(?:(?!<!--|-->)(?s:.))*+-->|/?[a-zA-Z][\w-]*+(?:$ATTRIBUTE)*+\s*+/?>)"""
        private val SPAN_OR_TAG = Regex("""(?<!`)(`++)(?s:.)*?(?<!`)\1(?!`)|$TAG""")
        private const val DESTINATION = """(?:<[^<>]*>|(?:[^\s()]|\([^\s()]*\))*+)"""
        private const val TITLE = """(?:"[^"]*"|'[^']*'|\([^()]*\))"""
        private const val TARGET = """](?:\(\s*+$DESTINATION(?:\s++$TITLE)?+\s*+\)|\[[^\[\]]*])"""
        private const val START = """(?:\[(?:[ xX]]|(?=[^\[\]]*+$TARGET))|[\s\p{Z}>*_~+-]|$TAG|&#?\w+;)*+"""
        private const val NAME = "(Severity|Files|Status)"
        private const val MARKUP = """(?:[\s\p{Z}*_~`]|$TARGET|$TAG)*+"""
        private const val COLON = """(?::|&(?i:#0*58|#x0*3a|colon);)"""
        private const val CLOSING = """(?:\*|_++(?![\p{L}\p{N}])|$TAG)*+"""
        private val FIELD = Regex("$START$NAME$MARKUP$COLON$CLOSING(.*)")
        private val SPAN_FIELD =
            Regex("""$START(`++)\s*+$NAME\s*+(?:\1$MARKUP$COLON|$COLON\s*+\1)$CLOSING(?![,;.)])(.*)""")
        private val SPREAD = Regex("""$NAME($MARKUP)$COLON([^\n]*)""")
        private val HTML_FIELD = Regex("""(?<![\p{L}\p{N}])$NAME$MARKUP$COLON""")
    }
}
