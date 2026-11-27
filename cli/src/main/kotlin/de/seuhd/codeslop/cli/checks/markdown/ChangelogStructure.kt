package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation

/**
 * The structure of a changelog after Keep a Changelog 1.1.0: a version heading per release, newest first, the sections
 * of [ChangelogSettings.sections] in their order, each once, and only bullets in each section. A line indented by two
 * spaces continues the bullet above it, also after a blank line, as in Markdown. A release up to `lastReleaseBeforeCap`
 * may open with a paragraph before its first section, and the cap of `maxBulletLines` lines per bullet applies only to
 * the later releases, because the released entries are a record. The settings can allow the sections in any order,
 * keep the order of the releases up to a record date, allow text before the first section, and limit the sentences
 * of a bullet.
 */
class ChangelogStructure(
    private val settings: ChangelogSettings,
    private val source: String
) {
    /** Returns the violations of the changelog at [path] with the [lines]. */
    fun check(
        path: String,
        lines: List<String>
    ): List<Violation> {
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

    private inner class Scan(
        private val path: String
    ) {
        val violations = mutableListOf<Violation>()
        private var versions = listOf<String>()
        private var date = ""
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
                versions.isNotEmpty() && section < 0 && settings.versionText -> readText(index, line)
                versions.isNotEmpty() && (section >= 0 || capped()) -> readEntry(index, line)
            }
        }

        private fun capped() =
            settings.lastReleaseBeforeCap == null ||
                versions.lastOrNull()?.let { newer(it, settings.lastReleaseBeforeCap) } ?: false

        /** Whether the current version is a release up to the record date, which keeps its order and its bullets. */
        private fun record() =
            settings.recordDate != null && versions.lastOrNull() != UNRELEASED && date <= settings.recordDate

        private fun readVersion(
            index: Int,
            line: String
        ) {
            endSection(index)
            val version = VERSION.matchEntire(line)
            val dated = version?.groupValues?.get(2)?.isNotEmpty() == true
            val unreleased = version?.groupValues?.get(1) == UNRELEASED
            if (version == null || dated == unreleased) {
                fail(index, "a version heading is '## [Unreleased]' or '## [x.y.z] - YYYY-MM-DD'.")
            }
            version?.groupValues?.get(1)?.let { name ->
                if (versions.isNotEmpty() && !newer(versions.last(), name)) {
                    fail(index, "the version $name is not older than the version above it.")
                }
                versions = versions + name
                date = version.groupValues[2]
            }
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
            if (versions.isEmpty() || next < 0 || misplaced) {
                val order = if (settings.anyOrder) "" else ", in this order"
                fail(index, "the sections of a version are ${settings.sections.joinToString()}$order, each once.")
            }
            seen = seen + heading
            section = if (ordered) maxOf(section, next) else maxOf(next, 0)
            name = if (ordered && section >= 0) settings.sections[section] else heading
            bullets = 0
            bulletStart = -1
        }

        /** A line of a version before its first section: text, but no heading of another level. */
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

        /** Ends the open bullet and checks its sentences in a version after `sentencesAfter`. */
        private fun endBullet() {
            val max = settings.maxBulletSentences
            val counted = settings.sentencesAfter?.let { after -> versions.lastOrNull()?.let { newer(it, after) } }
            val checked = counted != false && !record()
            if (bulletStart >= 0 && max != null && checked) {
                val count = Sentences.count(if (settings.sentencesInFirstLine) bulletFirstLine else bulletText)
                if (count > max) fail(bulletStart, "the bullet has $count sentences, more than $max ($source).")
            }
            bulletStart = -1
        }
    }

    private fun newer(
        above: String,
        below: String
    ): Boolean =
        when {
            above == UNRELEASED -> {
                below != UNRELEASED
            }

            below == UNRELEASED -> {
                false
            }

            else -> {
                val (a, b) = listOf(above, below).map { version -> version.split(".").map { it.toInt() } }
                a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
            }
        }

    private companion object {
        const val UNRELEASED = "Unreleased"
        val VERSION = Regex("""^## \[(Unreleased|\d+\.\d+\.\d+)](?: - (\d{4}-\d{2}-\d{2}))?$""")
    }
}

/**
 * The sentences of a changelog bullet, as pi-mail counted them (ADR-022): code spans, link targets, and quotations do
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
        return found.count { WORD.containsMatchIn(it) }
    }
}
