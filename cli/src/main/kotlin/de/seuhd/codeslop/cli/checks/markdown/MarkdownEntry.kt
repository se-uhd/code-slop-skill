package de.seuhd.codeslop.cli.checks.markdown

import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * The limits of one group of Markdown files, one path or a glob, from an entry of the limits file. The first entry
 * that matches a file applies.
 *
 * @property maxLines the most lines of the file, or null for no limit
 * @property includeUnscopedRules whether [maxLines] counts the rule files without `paths`, which load with the file
 * @property changelog the settings of [ChangelogStructure], or null for a file that is not the changelog
 * @property adr the settings of [AdrStructure], or null for a file that is not an ADR
 * @property source where the limits come from, which the message of a violation repeats
 */
data class MarkdownEntry(
    val path: String?,
    val glob: String?,
    val maxLines: Int?,
    val maxSectionLines: Int?,
    val includeUnscopedRules: Boolean,
    val changelog: ChangelogSettings?,
    val adr: AdrSettings?,
    val source: String
) {
    private val matcher = glob?.let { FileSystems.getDefault().getPathMatcher("glob:$it") }

    /** @param path the path of a Markdown file, relative to the root of the repository */
    fun matches(path: String): Boolean = path == this.path || matcher?.matches(Path.of(path)) == true
}

/**
 * @property lastReleaseBeforeCap the last release whose bullets may be longer, or null when the cap applies to all
 */
data class ChangelogSettings(
    val maxBulletLines: Int,
    val lastReleaseBeforeCap: String?,
    /** Whether a blank line ends a bullet, so that an indented line after it is no continuation. */
    val blankLineEndsBullet: Boolean = false
)

/**
 * @property template the path of the template, relative to the root of the repository
 * @property maxOptions the most considered options, or null for no limit
 * @property maxSectionLines the most lines with text in a section, by the name of its heading, such as `Context`
 */
data class AdrSettings(
    val template: String,
    val minOptions: Int,
    val maxOptions: Int?,
    val maxSectionLines: Map<String, Int>,
    /** The markers of a bullet of Involved and Considered Options. */
    val bullets: List<String> = listOf("- ", "* "),
    /** The message of an invalid status, or null for the default. */
    val statusMessage: String? = null
)
