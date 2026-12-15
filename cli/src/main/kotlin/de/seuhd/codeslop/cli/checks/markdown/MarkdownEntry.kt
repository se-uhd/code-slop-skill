package de.seuhd.codeslop.cli.checks.markdown

import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * The limits of one group of Markdown files, one path or a glob, from an entry of the limits file. The first entry
 * that matches a file applies.
 *
 * @property maxLines the maximum lines of the file, or null for no limit
 * @property maxLinesTogether the maximum total lines of the files that the entry names, even an earlier entry, or null
 * @property lineLength whether the line length applies, which an entry turns off for a prompt or a test input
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
 * @property maxBulletLines the maximum lines of a bullet, or 0 for no limit
 * @property lastReleaseBeforeCap the last release whose bullets may be longer, or null when the cap applies to all
 * @property sections the names of the sections of a version, in their order
 * @property anyOrder whether the sections of a version may come in any order, each once
 * @property recordDate the date up to which the order of sections and the sentences of a release are unchecked, or null
 * @property versionText whether a version may hold text before its first section
 * @property maxBulletSentences the maximum sentences of a bullet, or null for no limit
 * @property sentencesAfter the release after which [maxBulletSentences] applies, or null for every version
 * @property sentencesInFirstLine whether [maxBulletSentences] counts the first line of a bullet only, as textcheck did
 * @property versionPattern the pattern of the version of a release heading, SemVer and CalVer by default
 */
data class ChangelogSettings(
    val maxBulletLines: Int,
    val lastReleaseBeforeCap: String?,
    /** Whether a blank line ends a bullet, so that an indented line after it is not a continuation. */
    val blankLineEndsBullet: Boolean = false,
    val sections: List<String> = KEEP_A_CHANGELOG,
    val anyOrder: Boolean = false,
    val recordDate: String? = null,
    val versionText: Boolean = false,
    val maxBulletSentences: Int? = null,
    val sentencesAfter: String? = null,
    val sentencesInFirstLine: Boolean = false,
    val versionPattern: String = VERSION_PATTERN
) {
    companion object {
        /** The sections of Keep a Changelog 1.1.0 in their order. */
        val KEEP_A_CHANGELOG = listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")

        /** A number, parts after `.`, `-`, or `_`, and build metadata, as in `1.0.0-rc.1` and `2026-11_rev1`. */
        const val VERSION_PATTERN = """\d+(?:[._-][0-9A-Za-z]+)*(?:\+[0-9A-Za-z.-]+)?"""
    }
}

/**
 * @property template the path of the template, relative to the root of the repository
 * @property maxOptions the maximum number of considered options, or null for no limit
 * @property maxSectionLines the maximum lines with text in a section, by the name of its heading, such as `Context`
 * @property fileName the pattern of a record file name, a number of three or more digits and kebab case by default
 */
data class AdrSettings(
    val template: String,
    val minOptions: Int = 0,
    val maxOptions: Int? = null,
    val maxSectionLines: Map<String, Int> = emptyMap(),
    /** The markers of a bullet of Involved and Considered Options. */
    val bullets: List<String> = listOf("- ", "* "),
    /** The message of an invalid status, or null for the default. */
    val statusMessage: String? = null,
    val fileName: String = FILE_NAME,
    /**
     * Whether the numbers of the records of a folder run from 1 without a gap
     * (`decision-records-numbered-without-gaps`).
     */
    val numbered: Boolean = true
) {
    companion object {
        /** A number of three or more digits and words in kebab case, as in `001-name.md` and `0001-name.md`. */
        const val FILE_NAME = """\d{3,}-[a-z0-9]+(?:-[a-z0-9]+)*\.md"""
    }
}
