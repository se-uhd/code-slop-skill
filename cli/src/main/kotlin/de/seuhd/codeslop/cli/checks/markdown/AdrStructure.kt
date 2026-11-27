package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The structure of an ADR after its template: the sections and metadata headings of the template in its order, a status
 * from the status line of the template, a date, the people involved, the number of options, and the section lengths.
 *
 * @property source where the limits come from, which the messages of the sizes repeat
 */
class AdrStructure(
    template: List<String>,
    private val settings: AdrSettings,
    private val source: String
) {
    private val sections = withoutComments(template).filter { it.startsWith("## ") }
    private val metadata = headingsBelow(withoutComments(template), "## Decision Metadata")
    private val statuses =
        firstLine(withoutComments(template), "### Status")?.split("/")
            ?: error("${settings.template} has no status line.")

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
        return (headingViolations(path, prose) + metadataViolations(prose, allAdrPaths) + sizeViolations(prose)).map {
            Violation(path, null, it)
        }
    }

    private fun headingViolations(
        path: String,
        prose: List<String>
    ): List<String> {
        val violations = mutableListOf<String>()
        if (!FILE.matches(path)) violations += "the name of an ADR is NNN-name-in-kebab-case.md."
        if (prose.firstOrNull()?.startsWith("# ") != true || prose.count { it.startsWith("# ") } != 1) {
            violations += "an ADR starts with its title as the only heading '# '."
        }
        if (prose.filter { it.startsWith("## ") } != sections) {
            violations += "the sections are ${sections.joinToString()}, in this order, as in ${settings.template}."
        }
        if (headingsBelow(prose, "## Decision Metadata") != metadata) {
            violations += "the metadata has the headings ${metadata.joinToString()}, in this order."
        }
        return violations
    }

    private fun metadataViolations(
        prose: List<String>,
        allAdrPaths: Set<String>
    ): List<String> {
        val violations = mutableListOf<String>()
        val status = firstParagraph(prose, "### Status")
        if (status == null || !isValidStatus(status, allAdrPaths)) {
            violations +=
                settings.statusMessage
                    ?: "the status is one of ${statuses.joinToString("/")} from ${settings.template}, and " +
                    "$SUPERSEDED_STATUS takes ' by [ADR-NNN](NNN-name.md)'. Another status takes ', $AMENDED_BY " +
                    "[ADR-NNN](NNN-name.md)' for each later ADR that changes a part of it. Each link names an existing ADR."
        }
        if (firstLine(prose, "### Date")?.let(::isDate) != true) violations += "the date is YYYY-MM-DD."
        if (body(prose, "### Involved").none(::isBullet)) violations += "Involved lists a person."
        return violations
    }

    private fun sizeViolations(prose: List<String>): List<String> {
        val violations = mutableListOf<String>()
        val options = body(prose, "## Considered Options").count(::isBullet)
        val max = settings.maxOptions
        if (options < settings.minOptions || (max != null && options > max)) {
            val range = if (max == null) "at least ${settings.minOptions}" else "${settings.minOptions} to $max"
            violations += "the ADR considers $options options, not $range ($source)."
        }
        settings.maxSectionLines.forEach { (name, limit) ->
            val size = body(prose, "## $name").count { it.isNotBlank() }
            if (size > limit) violations += "the section $name has $size lines, more than $limit ($source)."
        }
        return violations
    }

    private fun isBullet(line: String): Boolean = settings.bullets.any { line.startsWith(it) }

    private fun isValidStatus(
        status: String,
        allAdrPaths: Set<String>
    ): Boolean {
        val amendable = statuses.filter { it != SUPERSEDED_STATUS }.joinToString("|") { Regex.escape(it) }
        val form =
            Regex("($amendable)(, $AMENDED_BY $LINK_PATTERN)*").matches(status) ||
                Regex("$SUPERSEDED_STATUS by $LINK_PATTERN").matches(status)
        val folder = settings.template.substringBeforeLast('/', "")
        return form &&
            Regex(LINK_PATTERN).findAll(status).all {
                (if (folder.isEmpty()) "" else "$folder/") + it.groupValues[1] in allAdrPaths
            }
    }

    private fun firstLine(
        prose: List<String>,
        heading: String
    ): String? = body(prose, heading).firstOrNull { it.isNotBlank() }

    /** The first paragraph below [heading], with its lines joined by a space, so that a status can wrap. */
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

    companion object {
        private val FILE = Regex("""(.+/)?\d{3}-[a-z0-9]+(-[a-z0-9]+)*\.md""")
        private const val SUPERSEDED_STATUS = "Superseded"
        private const val AMENDED_BY = "amended by"
        private const val LINK_PATTERN = """\[ADR-\d{3}]\((\d{3}-[a-z0-9-]+\.md)\)"""
        private val NUMBER = Regex("""(?:^|/)(\d{3})-[^/]*$""")

        /**
         * Returns a violation when the numbers of the ADRs in a folder do not run from 001 to the highest without a
         * gap or a duplicate.
         *
         * @param adrPaths the paths of the ADRs
         */
        fun checkNumbering(adrPaths: Collection<String>): List<Violation> =
            adrPaths.groupBy { it.substringBeforeLast('/', "") }.toSortedMap().mapNotNull { (folder, paths) ->
                val numbers =
                    paths.mapNotNull {
                        NUMBER
                            .find(it)
                            ?.groupValues
                            ?.get(1)
                            ?.toInt()
                    }
                val last = numbers.maxOrNull() ?: 0
                if (numbers.sorted() == (1..last).toList()) {
                    null
                } else {
                    Violation(
                        folder,
                        null,
                        "the ADRs are numbered 001 to ${"%03d".format(last)} without a gap or a duplicate."
                    )
                }
            }
    }
}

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
