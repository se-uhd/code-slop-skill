package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Issue

/**
 * The structure of a changelog as Keep a Changelog 1.1.0 defines it. Each release has a version heading, newest first
 * in the order of [Versions]. A version has the sections of [ChangelogSettings.KEEP_A_CHANGELOG] in their order, each
 * once, and only bullets in each section. A line indented by two spaces continues the bullet above it, even after a
 * blank line. The check reads only the version heading of a release up to [ChangelogSettings.lastUncheckedRelease].
 */
class ChangelogStructure(
    private val settings: ChangelogSettings
) {
    private val pattern = Regex(ChangelogSettings.VERSION_PATTERN)
    private var dates = mapOf<String, String>()

    /** Returns the findings of the changelog at [path] with the [lines]. */
    fun check(
        path: String,
        lines: List<String>
    ): List<Issue> {
        val markdown = MarkdownLines(lines)
        val text = markdown.text().toMap()
        val visible = markdown.visible()
        val titles =
            lines.indices
                .associateWith { if (visible[it].startsWith("## ")) lines[it] else text[it].orEmpty() }
                .filterValues { it.startsWith("## ") }
        dates = titles.values.mapNotNull(HEADING::matchEntire).associate { it.groupValues[1] to it.groupValues[2] }
        val scan = Scan(path, titles, visible)
        if (lines.firstOrNull() != "# Changelog") {
            scan.fail(0, WRONG_TITLE, "the file starts with the heading '# Changelog'.")
        }
        lines
            .withIndex()
            .drop(1)
            .filterNot { [_, line] ->
                line.isBlank() || MarkdownLines.LINK_TARGET.matches(line)
            }.filterNot { it.index in markdown.underlines }
            .forEach { [index, line] -> scan.read(index, line) }
        scan.endSection(lines.size)
        return scan.issues
    }

    private data class Release(
        val name: String,
        val date: String
    )

    private inner class Scan(
        private val path: String,
        private val titles: Map<Int, String>,
        private val visible: List<String>
    ) {
        val issues = mutableListOf<Issue>()
        private var inVersion = false
        private var release: Release? = null
        private var last: Release? = null
        private var section = -1
        private var name = ""
        private var seen = setOf<String>()
        private var bullets = 0

        fun fail(
            index: Int,
            kind: String,
            message: String
        ) {
            issues += Issue(path, index + 1, message, kind = kind)
        }

        fun endSection(index: Int) {
            if (section >= 0 && bullets == 0) fail(index, EMPTY_SECTION, "the section $name has no bullet.")
        }

        fun read(
            index: Int,
            line: String
        ) {
            val title = titles[index]
            when {
                title != null -> readVersion(index, title, title == line)
                inVersion && unchecked() -> return
                visible[index].startsWith("### ") -> readSection(index, line)
                inVersion -> readEntry(index, line)
            }
        }

        private fun unchecked() =
            settings.lastUncheckedRelease?.let { last -> release?.let { !newer(it, named(last)) } } == true

        private fun readVersion(
            index: Int,
            title: String,
            asWritten: Boolean
        ) {
            endSection(index)
            val current = HEADING.matchEntire(title)?.let { Release(it.groupValues[1], it.groupValues[2]) }
            if (current != null && (current.date.isNotEmpty() || !unchecked())) release = current
            val valid = current != null && valid(current.name, current.date)
            if (if (asWritten) !valid else !unchecked()) {
                fail(
                    index,
                    MALFORMED_VERSION_HEADING,
                    "a version heading is '## [Unreleased]' or '## [<version>] - YYYY-MM-DD', and a version matches " +
                        "'${ChangelogSettings.VERSION_PATTERN}'."
                )
            }
            if (current != null) {
                if (last?.let { newer(it, current) } == false) {
                    fail(
                        index,
                        VERSION_OUT_OF_ORDER,
                        "the version ${current.name} is not older than the version above it."
                    )
                }
                last = current
            }
            inVersion = true
            section = -1
            seen = emptySet()
            bullets = 0
        }

        private fun readSection(
            index: Int,
            line: String
        ) {
            endSection(index)
            val heading = line.removePrefix("### ")
            val next = SECTIONS.indexOf(heading)
            if (!inVersion || heading in seen || next <= section) {
                val message = "the sections of a version are ${SECTIONS.joinToString()}, in this order, each once."
                fail(index, MISPLACED_SECTION, message)
            }
            seen = seen + heading
            section = maxOf(section, next)
            name = if (section >= 0) SECTIONS[section] else heading
            bullets = 0
        }

        private fun readEntry(
            index: Int,
            line: String
        ) {
            val continuation = line.startsWith("  ") && !line.startsWith("   ") && bullets > 0
            if (line.startsWith("- ") && section >= 0) {
                bullets++
            } else if (!continuation) {
                val message = "a section holds only bullets ('- ') and their continuation lines (two spaces)."
                fail(index, LINE_OUTSIDE_BULLET, message)
            }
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
            above.name == UNRELEASED -> {
                below.name != UNRELEASED
            }

            below.name == UNRELEASED -> {
                false
            }

            else -> {
                val order = Versions.compare(above.name, below.name)
                if (order == null) above.date.isEmpty() || above.date >= below.date else order > 0
            }
        }

    private companion object {
        const val UNRELEASED = "Unreleased"
        const val WRONG_TITLE = "wrong-title"
        const val EMPTY_SECTION = "empty-section"
        const val MALFORMED_VERSION_HEADING = "malformed-version-heading"
        const val VERSION_OUT_OF_ORDER = "version-out-of-order"
        const val MISPLACED_SECTION = "misplaced-section"
        const val LINE_OUTSIDE_BULLET = "line-outside-bullet"
        val SECTIONS = ChangelogSettings.KEEP_A_CHANGELOG
        val HEADING = Regex("""^## \[([^]]+)](?: - (\d{4}-\d{2}-\d{2}))?(?: \[YANKED])?$""")
    }
}
