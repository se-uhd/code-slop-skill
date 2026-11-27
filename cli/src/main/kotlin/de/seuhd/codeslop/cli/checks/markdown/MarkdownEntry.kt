package de.seuhd.codeslop.cli.checks.markdown

import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * The limits of one group of Markdown files, one path or a glob, from an entry of the limits file. The first entry
 * that matches a file applies.
 *
 * @property maxLines the most lines of the file, or null for no limit
 * @property maxLinesTogether the most lines of all files that the entry names together, whether or not an earlier
 *   entry applies to one of them, or null for no limit
 * @property lineLength whether the line length applies, which an entry turns off for text that a program reads as it
 *   is, such as a prompt or a test input
 * @property includeUnscopedRules whether [maxLines] counts the rule files without `paths`, which load with the file
 * @property changelog the settings of [ChangelogStructure], or null for a file that is not the changelog
 * @property adr the settings of [AdrStructure], or null for a file that is not an ADR
 * @property source where the limits come from, which the message of a violation repeats
 */
data class MarkdownEntry(
    private val path: String?,
    private val glob: String?,
    val maxLines: Int?,
    val maxSectionLines: Int?,
    val includeUnscopedRules: Boolean,
    val changelog: ChangelogSettings?,
    val adr: AdrSettings?,
    val source: String,
    val maxLinesTogether: Int? = null,
    val lineLength: Boolean = true
) {
    private val matcher = glob?.let { FileSystems.getDefault().getPathMatcher("glob:$it") }

    /** @param path the path of a Markdown file, relative to the root of the repository */
    fun matches(path: String): Boolean = path == this.path || matcher?.matches(Path.of(path)) == true
}

/**
 * @property maxBulletLines the most lines of a bullet, or 0 for no limit
 * @property lastReleaseBeforeCap the last release whose bullets may be longer, or null when the cap applies to all
 * @property sections the names of the sections of a version, in their order
 * @property anyOrder whether the sections of a version may come in any order, each once
 * @property recordDate the date up to which the releases are a record that keeps the order of its sections and the
 *   length of its bullets, or null
 * @property versionText whether a version may hold text before its first section
 * @property maxBulletSentences the most sentences of a bullet, or null for no limit
 * @property sentencesAfter the release after which [maxBulletSentences] applies, or null for every version
 * @property sentencesInFirstLine whether [maxBulletSentences] counts the first line of a bullet only, as textcheck did
 */
data class ChangelogSettings(
    val maxBulletLines: Int,
    val lastReleaseBeforeCap: String?,
    /** Whether a blank line ends a bullet, so that an indented line after it is no continuation. */
    val blankLineEndsBullet: Boolean = false,
    val sections: List<String> = KEEP_A_CHANGELOG,
    val anyOrder: Boolean = false,
    val recordDate: String? = null,
    val versionText: Boolean = false,
    val maxBulletSentences: Int? = null,
    val sentencesAfter: String? = null,
    val sentencesInFirstLine: Boolean = false
) {
    companion object {
        /** The sections of Keep a Changelog 1.1.0 in their order. */
        val KEEP_A_CHANGELOG = listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")
    }
}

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
