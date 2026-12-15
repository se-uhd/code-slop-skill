package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation

/**
 * The structure of a changelog as Keep a Changelog 1.1.0 defines it. Each release has a version heading, newest first
 * in the order of [Versions]. A version has the sections of [ChangelogSettings.sections] in their order, each once, and
 * only bullets in each section. A line indented by two spaces continues the bullet above it, even after a blank line. A
 * release up to `lastReleaseBeforeCap` may open with a paragraph, and the cap of `maxBulletLines` lines per bullet
 * applies only to later releases, because the entries of a published release stay as they are.
 */
class ChangelogStructure(
    private val settings: ChangelogSettings,
    private val source: String
) {
    private val pattern = Regex(settings.versionPattern)
    private var dates = mapOf<String, String>()

    /** Returns the violations of the changelog at [path] with the [lines]. */
    fun check(
        path: String,
        lines: List<String>
    ): List<Violation> {
        dates = lines.mapNotNull { HEADING.matchEntire(it) }.associate { it.groupValues[1] to it.groupValues[2] }
        val scan = Scan(path)
        if (lines.firstOrNull() != "# Changelog") scan.fail(0, "the file starts with the heading '# Changelog'.")
        lines
            .withIndex()
            .drop(1)
            .filterNot { (_, line) ->
                (line.isBlank() && !settings.blankLineEndsBullet) || MarkdownLines.LINK_TARGET.matches(line)
            }.forEach { (index, line) -> scan.read(index, line) }
        scan.endSection(lines.size)
        return scan.violations
    }

    private data class Release(
        val name: String,
        val date: String
    )

    private inner class Scan(
        private val path: String
    ) {
        val violations = mutableListOf<Violation>()
        private var inVersion = false
        private var release: Release? = null
        private var last: Release? = null
        private var section = -1
        private var name = ""
        private var seen = setOf<String>()
        private var bullets = 0
        private var bulletStart = -1
        private var bulletLines = 0
        private var bulletText = ""
        private var bulletFirstLine = ""

        fun fail(
            index: Int,
            message: String
        ) {
            violations += Violation(path, index + 1, message)
        }

        fun endSection(index: Int) {
            endBullet()
            if (section >= 0 && bullets == 0) fail(index, "the section $name has no bullet.")
        }

        fun read(
            index: Int,
            line: String
        ) {
            when {
                line.isBlank() && settings.blankLineEndsBullet -> endBullet()
                line.startsWith("## ") -> readVersion(index, line)
                line.startsWith("### ") -> readSection(index, line)
                inVersion && section < 0 && settings.versionText -> readText(index, line)
                inVersion && (section >= 0 || capped()) -> readEntry(index, line)
            }
        }

        private fun capped() =
            settings.lastReleaseBeforeCap == null ||
                release?.let { newer(it, named(settings.lastReleaseBeforeCap)) } ?: false

        private fun record() =
            settings.recordDate != null &&
                release?.let { it.name != UNRELEASED && it.date <= settings.recordDate } == true

        private fun readVersion(
            index: Int,
            line: String
        ) {
            endSection(index)
            val heading = HEADING.matchEntire(line)
            if (heading == null || !valid(heading.groupValues[1], heading.groupValues[2])) {
                fail(
                    index,
                    "a version heading is '## [Unreleased]' or '## [<version>] - YYYY-MM-DD', and a version matches " +
                        "'${settings.versionPattern}'."
                )
            }
            release = heading?.let { Release(it.groupValues[1], it.groupValues[2]) }
            release?.let { current ->
                if (last?.let { newer(it, current) } == false) {
                    fail(index, "the version ${current.name} is not older than the version above it.")
                }
                last = current
            }
            inVersion = true
            section = -1
            seen = emptySet()
            bullets = 0
            bulletStart = -1
        }

        private fun readSection(
            index: Int,
            line: String
        ) {
            endSection(index)
            val heading = line.removePrefix("### ")
            val next = settings.sections.indexOf(heading)
            val ordered = !settings.anyOrder && !record()
            val misplaced = heading in seen || (ordered && next <= section)
            if (!inVersion || next < 0 || misplaced) {
                val order = if (settings.anyOrder) "" else ", in this order"
                fail(index, "the sections of a version are ${settings.sections.joinToString()}$order, each once.")
            }
            seen = seen + heading
            section = if (ordered) maxOf(section, next) else maxOf(next, 0)
            name = if (ordered && section >= 0) settings.sections[section] else heading
            bullets = 0
            bulletStart = -1
        }

        private fun readText(
            index: Int,
            line: String
        ) {
            if (line.startsWith("#")) {
                fail(index, "the headings of a changelog are '# Changelog', versions ('## '), and sections ('### ').")
            }
        }

        private fun readEntry(
            index: Int,
            line: String
        ) {
            when {
                line.startsWith("- ") && section >= 0 -> {
                    endBullet()
                    bullets++
                    bulletStart = index
                    bulletLines = 1
                    bulletText = line.removePrefix("- ")
                    bulletFirstLine = bulletText
                }

                line.startsWith("  ") && !line.startsWith("   ") && bulletStart >= 0 -> {
                    bulletLines++
                    bulletText += " " + line.trim()
                    if (settings.maxBulletLines > 0 && bulletLines == settings.maxBulletLines + 1 && capped()) {
                        fail(bulletStart, "the bullet has more than ${settings.maxBulletLines} lines ($source).")
                    }
                }

                else -> {
                    fail(index, "a section holds only bullets ('- ') and their continuation lines (two spaces).")
                }
            }
        }

        private fun endBullet() {
            val max = settings.maxBulletSentences
            val counted = settings.sentencesAfter?.let { after -> release?.let { newer(it, named(after)) } }
            val checked = counted != false && !record()
            if (bulletStart >= 0 && max != null && checked) {
                val count = Sentences.count(if (settings.sentencesInFirstLine) bulletFirstLine else bulletText)
                if (count > max) fail(bulletStart, "the bullet has $count sentences, more than $max ($source).")
            }
            bulletStart = -1
        }
    }

    private fun valid(
        version: String,
        date: String
    ): Boolean = if (version == UNRELEASED) date.isEmpty() else date.isNotEmpty() && pattern.matches(version)

    private fun named(version: String) = Release(version, dates[version].orEmpty())

    private fun newer(
        above: Release,
        below: Release
    ): Boolean =
        when {
            above.name == UNRELEASED -> below.name != UNRELEASED
            below.name == UNRELEASED -> false
            else -> Versions.compare(above.name, below.name)?.let { it > 0 } ?: (above.date >= below.date)
        }

    private companion object {
        const val UNRELEASED = "Unreleased"
        val HEADING = Regex("""^## \[([^]]+)](?: - (\d{4}-\d{2}-\d{2}))?(?: \[YANKED])?$""")
    }
}

/**
 * The sentences of a changelog bullet, as pi-mail counted them (ADR-022): Code spans, link targets, and quotations do
 * not end a sentence, and neither does the period of an abbreviation such as `e.g.`.
 */
object Sentences {
    private val CODE = Regex("`[^`]*`")
    private val LINK = Regex("""\[([^]]*)]\([^)]*\)""")
    private val QUOTE = Regex("\"[^\"\\n]*\"|\u201c[^\u201d]*\u201d")
    private val END = Regex("""[.!?]+["')\]]*(?=\s|$)""")
    private val ABBREVIATION = Regex("""\b(?:e\.g|i\.e|etc|vs|cf|approx)\.$""", RegexOption.IGNORE_CASE)
    private val WORD = Regex("\\w")

    fun count(text: String): Int {
        val masked = QUOTE.replace(LINK.replace(CODE.replace(text, "C"), "$1"), "Q")
        val found = mutableListOf<String>()
        var start = 0
        for (match in END.findAll(masked)) {
            if (ABBREVIATION.containsMatchIn(masked.substring(0, match.range.first + 1))) continue
            found += masked.substring(start, match.range.last + 1).trim()
            start = match.range.last + 1
        }
        found += masked.substring(start).trim()
        return found.filter { WORD.containsMatchIn(it) }.size
    }
}
