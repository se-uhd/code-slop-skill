package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation

/**
 * The structure of a changelog after Keep a Changelog 1.1.0: a version heading per release, newest first, the sections
 * in the order of [SECTIONS], each once, and only bullets in each section. A line indented by two spaces continues the
 * bullet above it, also after a blank line, as in Markdown. A release up to `lastReleaseBeforeCap` may open with a
 * paragraph before its first section, and the cap of `maxBulletLines` lines per bullet applies only to the later
 * releases, because the released entries are a record.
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
        private var section = -1
        private var bullets = 0
        private var bulletStart = -1
        private var bulletLines = 0

        fun fail(
            index: Int,
            message: String
        ) {
            violations += Violation(path, index + 1, message)
        }

        fun endSection(index: Int) {
            if (section >= 0 && bullets == 0) fail(index, "the section ${SECTIONS[section]} has no bullet.")
        }

        fun read(
            index: Int,
            line: String
        ) {
            when {
                line.isBlank() && settings.blankLineEndsBullet -> bulletStart = -1
                line.startsWith("## ") -> readVersion(index, line)
                line.startsWith("### ") -> readSection(index, line)
                versions.isNotEmpty() && (section >= 0 || capped()) -> readEntry(index, line)
            }
        }

        private fun capped() =
            settings.lastReleaseBeforeCap == null ||
                versions.lastOrNull()?.let { newer(it, settings.lastReleaseBeforeCap) } ?: false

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
            }
            section = -1
            bullets = 0
            bulletStart = -1
        }

        private fun readSection(
            index: Int,
            line: String
        ) {
            endSection(index)
            val next = SECTIONS.indexOf(line.removePrefix("### "))
            if (versions.isEmpty() || next <= section) {
                fail(index, "the sections of a version are ${SECTIONS.joinToString()}, in this order, each once.")
            }
            section = maxOf(section, next)
            bullets = 0
            bulletStart = -1
        }

        private fun readEntry(
            index: Int,
            line: String
        ) {
            when {
                line.startsWith("- ") && section >= 0 -> {
                    bullets++
                    bulletStart = index
                    bulletLines = 1
                }

                line.startsWith("  ") && !line.startsWith("   ") && bulletStart >= 0 -> {
                    bulletLines++
                    if (bulletLines == settings.maxBulletLines + 1 && capped()) {
                        fail(bulletStart, "the bullet has more than ${settings.maxBulletLines} lines ($source).")
                    }
                }

                else -> {
                    fail(index, "a section holds only bullets ('- ') and their continuation lines (two spaces).")
                }
            }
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
        val SECTIONS = listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")
        val VERSION = Regex("""^## \[(Unreleased|\d+\.\d+\.\d+)](?: - (\d{4}-\d{2}-\d{2}))?$""")
    }
}
