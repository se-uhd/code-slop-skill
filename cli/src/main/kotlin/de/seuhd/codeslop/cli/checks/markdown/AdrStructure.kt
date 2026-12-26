package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Issue
import java.math.BigInteger
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The structure of an ADR as its template defines it: the sections in their order, the metadata headings, the statuses,
 * and a date, people, and options where the template has them. A status or a date is the text below its heading, the
 * rest of a line such as `Date:` in the template of Michael Nygard, or a key of the front matter, as in MADR.
 */
class AdrStructure(
    template: List<String>,
    private val settings: AdrSettings
) {
    private val template = AdrTemplate(template)

    /**
     * Returns the findings of an ADR.
     *
     * @param path the path of the ADR, relative to the root of the repository
     * @param allAdrPaths the paths of all ADRs, which the links of a status must name
     */
    fun check(
        path: String,
        lines: List<String>,
        allAdrPaths: Set<String>
    ): List<Issue> {
        val prose = withoutComments(MarkdownLines(lines).prose().map { it.second })
        val record = FrontMatter(lines)
        return buildList {
            addAll(headingIssues(path, prose))
            addAll(metadataIssues(prose, record, allAdrPaths))
            addAll(optionIssues(prose))
        }.map { [kind, message] -> Issue(path, null, message, kind = kind) }
    }

    private fun headingIssues(
        path: String,
        prose: List<String>
    ): List<Pair<String, String>> {
        val issues = mutableListOf<Pair<String, String>>()
        if (!FILE_NAME.matches(path.substringAfterLast('/'))) {
            issues += WRONG_FILE_NAME to "the name of an ADR matches '${AdrSettings.FILE_NAME}'."
        }
        val title = prose.firstOrNull { it.isNotBlank() }?.startsWith("# ") == true
        if (!title || prose.filter { it.startsWith("# ") }.size != 1) {
            issues += WRONG_TITLE to "an ADR starts with its title as the only heading '# '."
        }
        if (!template.ordered(prose.filter { it.startsWith("## ") })) {
            issues += SECTION_OUT_OF_ORDER to
                "the sections are ${template.sections.joinToString { it.label }}, in this order, as in " +
                "${settings.template}."
        }
        if (headingsBelow(prose, METADATA) != template.metadata) {
            issues += WRONG_METADATA_HEADING to
                "the metadata has the headings ${template.metadata.joinToString()}, in this order."
        }
        return issues
    }

    private fun metadataIssues(
        prose: List<String>,
        record: FrontMatter,
        allAdrPaths: Set<String>
    ): List<Pair<String, String>> {
        val issues = mutableListOf<Pair<String, String>>()
        template.status?.let { place ->
            val status = read(place, prose, record)
            val kind = if (template.skips(place, status)) null else statusKind(status, allAdrPaths)
            if (kind != null) issues += kind to template.statusMessage(settings.template)
        }
        template.date?.let { place ->
            val date = read(place, prose, record, paragraph = false)
            if (!template.skips(place, date) && date?.let(::isDate) != true) {
                issues += MALFORMED_DATE to "the date is YYYY-MM-DD."
            }
        }
        val involved = template.involved
        if (involved != null && body(prose, involved).none(::isBullet)) {
            issues += MISSING_PERSON to "Involved lists a person."
        }
        return issues
    }

    private fun optionIssues(prose: List<String>): List<Pair<String, String>> {
        val count = body(prose, OPTIONS).filter(::isBullet).size
        val max = settings.maxOptions
        if (!template.needsOptions(prose) || !outside(count, max)) return emptyList()
        val range = if (max == null) "at least ${settings.minOptions}" else "${settings.minOptions} to $max"
        return listOf(WRONG_NUMBER_OF_OPTIONS to "the ADR has $count considered options, not $range.")
    }

    private fun outside(
        count: Int,
        max: Int?
    ): Boolean = count < settings.minOptions || (max != null && count > max)

    private fun isBullet(line: String): Boolean = BULLETS.any { line.startsWith(it) }

    private fun statusKind(
        status: String?,
        allAdrPaths: Set<String>
    ): String? {
        val folder = settings.template.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val numbers = allAdrPaths.filter { it.startsWith(folder) }.mapNotNull(::number).toSet()
        val links = status?.let { LINK.findAll(it).all { link -> folder + link.groupValues[1] in allAdrPaths } }
        val ids =
            status?.takeIf { template.bare }?.let {
                BARE.findAll(LINK.replace(it, "")).all { id -> id.groupValues[1].toBigInteger() in numbers }
            }
        return when {
            status.isNullOrBlank() || links != true || ids == false -> MISSING_STATUS
            !template.form(status) -> UNKNOWN_STATUS
            else -> null
        }
    }

    companion object {
        private const val WRONG_FILE_NAME = "wrong-file-name"
        private const val WRONG_TITLE = "wrong-title"
        private const val SECTION_OUT_OF_ORDER = "section-out-of-order"
        private const val WRONG_METADATA_HEADING = "wrong-metadata-heading"
        private const val MISSING_STATUS = "missing-status"
        private const val UNKNOWN_STATUS = "unknown-status"
        private const val MALFORMED_DATE = "malformed-date"
        private const val MISSING_PERSON = "missing-person"
        private const val WRONG_NUMBER_OF_OPTIONS = "wrong-number-of-options"
        private const val SKIPPED_NUMBER = "skipped-adr-number"
        private const val DUPLICATE_NUMBER = "duplicate-adr-number"
        private val NUMBER = Regex("""(?:^|/)(\d+)-[^/]*$""")
        private val FILE_NAME = Regex(AdrSettings.FILE_NAME)

        private fun number(path: String): BigInteger? =
            NUMBER
                .find(path)
                ?.groupValues
                ?.get(1)
                ?.toBigInteger()

        /**
         * Returns a finding of a folder of ADRs whose numbers skip a number from 1 to the highest, and one whose
         * numbers name several ADRs. The message pads the numbers to the digits of the longest number in a file name. A
         * number may have any count of digits, such as a timestamp.
         */
        fun checkNumbering(adrPaths: Collection<String>): List<Issue> =
            adrPaths.groupBy { it.substringBeforeLast('/', "") }.toSortedMap().flatMap { [folder, paths] ->
                numbering(folder, paths.mapNotNull { NUMBER.find(it)?.groupValues?.get(1) })
            }

        private fun numbering(
            folder: String,
            found: List<String>
        ): List<Issue> {
            if (found.isEmpty()) return emptyList()
            val numbers = found.map { it.toBigInteger() }
            val last = numbers.max()
            val width = found.maxOf(String::length)
            val pad = { number: BigInteger -> "%0${width}d".format(number) }
            val distinct = numbers.toSet()
            val skipped =
                generateSequence(BigInteger.ONE) { it.inc() }.takeWhile { it <= last }.firstOrNull { it !in distinct }
            val outside = distinct.filter { it < BigInteger.ONE }.sorted()
            val duplicates =
                numbers
                    .groupingBy { it }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
                    .sorted()
            val range = "the ADRs are numbered ${pad(BigInteger.ONE)} to ${pad(last)}"
            val gap =
                when {
                    skipped != null -> "no ADR has the number ${pad(skipped)}"
                    outside.isNotEmpty() -> "${outside.joinToString { pad(it) }} is outside this range"
                    else -> null
                }
            val twice = "more than one ADR has the number ${duplicates.joinToString { pad(it) }}"
            return listOfNotNull(
                gap?.let { Issue(folder, null, "$range without a gap, but $it.", kind = SKIPPED_NUMBER) },
                duplicates.takeIf { it.isNotEmpty() }?.let {
                    Issue(folder, null, "$range without a duplicate, but $twice.", kind = DUPLICATE_NUMBER)
                }
            )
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

    fun needsOptions(record: List<String>): Boolean =
        sections.any { it.heading == OPTIONS && (!it.optional || OPTIONS in record) }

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
private val BULLETS = listOf("- ", "* ")
private val LINK = Regex("""\[[^\[\]]*+]\(([^()\s]+\.md)\)""")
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
