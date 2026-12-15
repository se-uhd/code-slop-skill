package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The structure of an ADR as its template defines it: the sections in their order, the metadata headings, the statuses,
 * and a date, people, and options where the template has them. A status or a date is the text below its heading, the
 * rest of a line such as `Date:` in the template of Michael Nygard, or a key of the front matter, as in MADR.
 *
 * @property source where the limits come from, which the size messages repeat
 */
class AdrStructure(
    template: List<String>,
    private val settings: AdrSettings,
    private val source: String
) {
    private val template = AdrTemplate(template)
    private val fileName = Regex(settings.fileName)

    /**
     * Returns the violations of an ADR.
     *
     * @param path the path of the ADR, relative to the root of the repository
     * @param allAdrPaths the paths of all ADRs, which the links of a status must name
     */
    fun check(
        path: String,
        lines: List<String>,
        allAdrPaths: Set<String>
    ): List<Violation> {
        val prose = withoutComments(MarkdownLines(lines).prose().map { it.second })
        val record = FrontMatter(lines)
        return buildList {
            addAll(headingViolations(path, prose))
            addAll(metadataViolations(prose, record, allAdrPaths))
            addAll(sizeViolations(prose))
        }.map { Violation(path, null, it) }
    }

    private fun headingViolations(
        path: String,
        prose: List<String>
    ): List<String> {
        val violations = mutableListOf<String>()
        if (!fileName.matches(path.substringAfterLast('/'))) {
            violations += "the name of an ADR matches '${settings.fileName}'."
        }
        val title = prose.firstOrNull { it.isNotBlank() }?.startsWith("# ") == true
        if (!title || prose.filter { it.startsWith("# ") }.size != 1) {
            violations += "an ADR starts with its title as the only heading '# '."
        }
        if (!template.ordered(prose.filter { it.startsWith("## ") })) {
            violations += "the sections are ${template.sections.joinToString { it.label }}, in this order, as in " +
                "${settings.template}."
        }
        if (headingsBelow(prose, METADATA) != template.metadata) {
            violations += "the metadata has the headings ${template.metadata.joinToString()}, in this order."
        }
        return violations
    }

    private fun metadataViolations(
        prose: List<String>,
        record: FrontMatter,
        allAdrPaths: Set<String>
    ): List<String> {
        val violations = mutableListOf<String>()
        template.status?.let { place ->
            val status = read(place, prose, record)
            if (!template.skips(place, status) && !valid(status, allAdrPaths)) {
                violations += settings.statusMessage ?: template.statusMessage(settings.template)
            }
        }
        template.date?.let { place ->
            val date = read(place, prose, record, paragraph = false)
            if (!template.skips(place, date) && date?.let(::isDate) != true) violations += "the date is YYYY-MM-DD."
        }
        val involved = template.involved
        if (involved != null && body(prose, involved).none(::isBullet)) violations += "Involved lists a person."
        return violations
    }

    private fun sizeViolations(prose: List<String>): List<String> {
        val violations = mutableListOf<String>()
        val count = body(prose, OPTIONS).filter(::isBullet).size
        val max = settings.maxOptions
        if (template.options && outside(count, max)) {
            val range = if (max == null) "at least ${settings.minOptions}" else "${settings.minOptions} to $max"
            violations += "the ADR has $count considered options, not $range ($source)."
        }
        settings.maxSectionLines.forEach { (name, limit) ->
            val size = body(prose, "## $name").filter { it.isNotBlank() }.size
            if (size > limit) violations += "the section $name has $size lines, more than $limit ($source)."
        }
        return violations
    }

    private fun outside(
        count: Int,
        max: Int?
    ): Boolean = count < settings.minOptions || (max != null && count > max)

    private fun isBullet(line: String): Boolean = settings.bullets.any { line.startsWith(it) }

    private fun valid(
        status: String?,
        allAdrPaths: Set<String>
    ): Boolean {
        val folder = settings.template.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val numbers = allAdrPaths.filter { it.startsWith(folder) }.mapNotNull(::number).toSet()
        val links = status?.let { LINK.findAll(it).all { link -> folder + link.groupValues[1] in allAdrPaths } }
        val ids =
            status?.takeIf { template.bare }?.let {
                BARE.findAll(LINK.replace(it, "")).all { id -> id.groupValues[1].toInt() in numbers }
            }
        return status != null && template.form(status) && links == true && ids != false
    }

    companion object {
        private val NUMBER = Regex("""(?:^|/)(\d+)-[^/]*$""")

        private fun number(path: String): Int? =
            NUMBER
                .find(path)
                ?.groupValues
                ?.get(1)
                ?.toInt()

        /**
         * Returns a violation when the numbers of the ADRs in a folder do not run from 1 to the highest without a gap
         * or a duplicate. The message pads the numbers to the digits of the longest number in a file name.
         */
        fun checkNumbering(adrPaths: Collection<String>): List<Violation> =
            adrPaths.groupBy { it.substringBeforeLast('/', "") }.toSortedMap().mapNotNull { (folder, paths) ->
                val found = paths.mapNotNull { NUMBER.find(it)?.groupValues?.get(1) }
                val numbers = found.map { it.toInt() }
                val last = numbers.maxOrNull() ?: 0
                val width = found.maxOfOrNull(String::length) ?: 0
                if (numbers.sorted() == (1..last).toList()) {
                    null
                } else {
                    val first = "%0${width}d".format(1)
                    val highest = "%0${width}d".format(last)
                    Violation(folder, null, "the ADRs are numbered $first to $highest without a gap or a duplicate.")
                }
            }
    }
}

private class AdrTemplate(
    template: List<String>
) {
    private val front = FrontMatter(template)
    private val text = MarkdownLines(template).text().map { it.second }
    private val lines = withoutComments(text)
    val sections = sections(text)
    val metadata = headingsBelow(lines, METADATA)
    val status = place(STATUS)
    val date = place(DATE)
    val involved = headingOf(INVOLVED)
    val options = sections.any { it.heading == OPTIONS }
    private val line = status?.let { read(it, lines, front) }
    private val statuses = line?.let(::statuses)
    private val successor = statuses?.firstOrNull { it.equals(SUPERSEDED, ignoreCase = true) }
    val bare = line?.let { BARE.containsMatchIn(LINK.replace(it, "")) } == true

    fun ordered(found: List<String>): Boolean {
        var next = 0
        val matched =
            found.all { heading ->
                val at = (next until sections.size).firstOrNull { sections[it].heading == heading }
                val skipped = at != null && (next until at).all { sections[it].optional }
                if (at != null) next = at + 1
                skipped
            }
        return matched && (next until sections.size).all { sections[it].optional }
    }

    fun skips(
        place: Place,
        value: String?
    ): Boolean = value == null && place is Place.Key && front.optional

    fun form(status: String): Boolean {
        if (statuses == null) return status.isNotBlank()
        val reference = if (bare) "(?:$LINK_FORM|ADR-\\d+)" else LINK_FORM
        val amendable = statuses.filter { it != successor }.joinToString("|") { Regex.escape(it) }
        return Regex("($amendable)(, $AMENDED_BY $reference)*").matches(status) ||
            successor?.let { Regex("${Regex.escape(it)} by $reference").matches(status) } == true
    }

    fun statusMessage(path: String): String =
        if (statuses == null) {
            "the ADR has a status, as in $path, and each link of the status names an existing ADR."
        } else {
            val succeeded =
                successor?.let {
                    ", and $it takes ' by [ADR-NNN](NNN-name.md)'" + if (bare) " or ' by ADR-NNN'" else ""
                }
            "the status is one of ${statuses.joinToString("/")} from $path${succeeded.orEmpty()}. Another status " +
                "takes ', $AMENDED_BY [ADR-NNN](NNN-name.md)' for each later ADR that changes a part of it. Each " +
                "link names an existing ADR."
        }

    private fun place(name: String): Place? {
        val heading = headingOf(name)
        val prefix = "$name:"
        return when {
            heading != null -> Place.Heading(heading)
            lines.any { it.startsWith(prefix) } -> Place.Line(prefix)
            name.lowercase() in front.values -> Place.Key(name.lowercase())
            else -> null
        }
    }

    private fun headingOf(name: String): String? = listOf("### $name", "## $name").firstOrNull { it in lines }

    private companion object {
        val PLACEHOLDER = Regex("""^[A-Z_ ]+$""")
        val OPTIONAL = Regex("""\s*\(optional\)\s*$""", RegexOption.IGNORE_CASE)

        fun statuses(line: String): List<String>? {
            val words =
                line
                    .replace(Regex("""[{}"']"""), "")
                    .split('/', '|')
                    .map { it.trim().substringBefore(' ') }
                    .filter { word -> word.any(Char::isLetter) }
            val placeholder = words.size == 1 && ('{' in line || PLACEHOLDER.matches(words.single()))
            return words.takeUnless { it.isEmpty() || placeholder }
        }

        fun sections(text: List<String>): List<Section> {
            val sections = mutableListOf<Section>()
            var inComment = false
            var marked = false
            for (line in text) {
                val trimmed = line.trim()
                val comment = inComment || trimmed.startsWith("<!--")
                when {
                    comment -> {
                        marked = marked || "optional" in trimmed.lowercase()
                    }

                    trimmed.startsWith("## ") -> {
                        sections += Section(trimmed.replace(OPTIONAL, ""), marked || OPTIONAL.containsMatchIn(trimmed))
                        marked = false
                    }

                    trimmed.isNotEmpty() -> {
                        marked = false
                    }
                }
                inComment = comment && "-->" !in trimmed
            }
            return sections
        }
    }
}

private sealed interface Place {
    data class Heading(
        val heading: String
    ) : Place

    data class Line(
        val prefix: String
    ) : Place

    data class Key(
        val key: String
    ) : Place
}

private data class Section(
    val heading: String,
    val optional: Boolean
) {
    val label: String get() = if (optional) "$heading (optional)" else heading
}

private class FrontMatter(
    lines: List<String>
) {
    private val block =
        lines
            .takeIf { it.firstOrNull() == "---" }
            ?.drop(1)
            ?.let { rest -> rest.take(rest.indexOf("---").coerceAtLeast(0)) }
            .orEmpty()
    val values: Map<String, String> =
        block.mapNotNull { KEY_LINE.matchEntire(it) }.associate {
            it.groupValues[1] to
                it.groupValues[2]
                    .trim()
                    .removeSurrounding("\"")
                    .removeSurrounding("'")
        }
    val optional: Boolean = OPTIONAL_COMMENT.containsMatchIn(block.joinToString("\n"))
}

private const val METADATA = "## Decision Metadata"
private const val OPTIONS = "## Considered Options"
private const val STATUS = "Status"
private const val DATE = "Date"
private const val INVOLVED = "Involved"
private const val SUPERSEDED = "Superseded"
private const val AMENDED_BY = "amended by"
private const val LINK_FORM = """\[ADR-\d+]\(\d+-[a-z0-9-]+\.md\)"""
private val LINK = Regex("""\[[^]]*]\(([^)\s]+\.md)\)""")
private val BARE = Regex("""\bADR-(\d+)\b""")
private val KEY_LINE = Regex("""^([A-Za-z][\w-]*):\s*(.*)$""")
private val OPTIONAL_COMMENT = Regex("""^\s*#.*optional""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

private fun read(
    place: Place,
    prose: List<String>,
    record: FrontMatter,
    paragraph: Boolean = true
): String? =
    when (place) {
        is Place.Heading -> if (paragraph) firstParagraph(prose, place.heading) else firstLine(prose, place.heading)
        is Place.Line -> prose.firstOrNull { it.startsWith(place.prefix) }?.removePrefix(place.prefix)?.trim()
        is Place.Key -> record.values[place.key]
    }

private fun firstLine(
    prose: List<String>,
    heading: String
): String? = body(prose, heading).firstOrNull { it.isNotBlank() }

private fun firstParagraph(
    prose: List<String>,
    heading: String
): String? =
    body(prose, heading)
        .dropWhile { it.isBlank() }
        .takeWhile { it.isNotBlank() }
        .joinToString(" ")
        .ifEmpty { null }

private fun body(
    prose: List<String>,
    heading: String
): List<String> {
    val start = prose.indexOf(heading)
    if (start < 0) return emptyList()
    val level = heading.substringBefore(" ")
    return prose.drop(start + 1).takeWhile { line ->
        !line.startsWith("#") || line.substringBefore(" ").length > level.length
    }
}

private fun headingsBelow(
    lines: List<String>,
    heading: String
): List<String> =
    lines
        .dropWhile {
            it != heading
        }.drop(1)
        .takeWhile { !it.startsWith("## ") }
        .filter { it.startsWith("### ") }

private fun withoutComments(lines: List<String>): List<String> {
    var inComment = false
    return lines.filter { line ->
        if (line.trimStart().startsWith("<!--")) inComment = true
        val kept = !inComment
        if (inComment && line.contains("-->")) inComment = false
        kept
    }
}

private fun isDate(text: String): Boolean =
    try {
        LocalDate.parse(text)
        true
    } catch (_: DateTimeParseException) {
        false
    }
