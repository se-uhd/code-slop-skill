package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.catalog.RuleSwitches
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * The Markdown rules of a repository: `keep-a-changelog` for `CHANGELOG.md` at the root and
 * `architecture-decision-record` for the records in the folder of the ADR template. Each is null while `[rules]` turns
 * it off, and [adr] is also null without a template.
 */
class MarkdownRules(
    val changelog: ChangelogSettings?,
    val adr: AdrSettings?
) {
    /** The paths among [paths] whose lines [check] reads: the changelog, the template, and the records. */
    fun files(paths: Collection<String>): List<String> =
        paths.filter { path ->
            (changelog != null && path == CHANGELOG) || adr?.let { path == it.template || it.isRecord(path) } == true
        }

    /** The findings of [files], the lines of each path that [files] of the list returned, with the template. */
    fun check(files: Map<String, List<String>>): List<Issue> =
        buildList {
            if (changelog != null) files[CHANGELOG]?.let { addAll(ChangelogStructure(changelog).check(CHANGELOG, it)) }
            val settings = adr ?: return@buildList
            val template = files[settings.template] ?: return@buildList
            val records = files.keys.filter(settings::isRecord).toSortedSet()
            val structure = AdrStructure(template, settings)
            records.forEach { addAll(structure.check(it, files.getValue(it), records)) }
            addAll(AdrStructure.checkNumbering(records))
        }

    companion object {
        /** The path of the changelog, relative to the root of the repository. */
        const val CHANGELOG = "CHANGELOG.md"

        /** The rule ID of the format of a changelog. */
        const val CHANGELOG_RULE = "keep-a-changelog"

        /** The rule ID of the structure of an architecture decision record. */
        const val ADR_RULE = "architecture-decision-record"

        private const val LAST_UNCHECKED_RELEASE = "last-unchecked-release"
        private const val TEMPLATE = "template"
        private const val TEMPLATE_FILE = "template.md"
        private const val MIN_OPTIONS = "min-options"
        private const val MAX_OPTIONS = "max-options"

        /**
         * The rules of [config] at [root], with `template` of `[rules.architecture-decision-record]` or the first
         * `template.md` in the folders of ADRs. Throws [ConfigException] for a template that is no file.
         */
        fun of(
            root: Path,
            config: Config
        ): MarkdownRules {
            val switches = RuleSwitches(config)
            val changelog =
                if (switches.enabled(CHANGELOG_RULE)) {
                    ChangelogSettings(switches.options(CHANGELOG_RULE).string(LAST_UNCHECKED_RELEASE))
                } else {
                    null
                }
            return MarkdownRules(changelog, if (switches.enabled(ADR_RULE)) adr(root, switches) else null)
        }

        private fun adr(
            root: Path,
            switches: RuleSwitches
        ): AdrSettings? {
            val options = switches.options(ADR_RULE)
            val named = options.string(TEMPLATE)
            val path =
                named ?: CommentPolicy.ADR_DIRECTORIES
                    .map { "$it/$TEMPLATE_FILE" }
                    .firstOrNull { root.resolve(it).isRegularFile() }
            val file = path?.let { RepositoryPaths.resolve(root, it, "[rules.$ADR_RULE] $TEMPLATE") }
            if (named != null && file?.isRegularFile() != true) {
                throw ConfigException("[rules.$ADR_RULE] $TEMPLATE names $named, which is no file.")
            }
            return file?.let {
                AdrSettings(RepositoryPaths.relative(root, it), options.int(MIN_OPTIONS) ?: 0, options.int(MAX_OPTIONS))
            }
        }
    }
}

/**
 * The options of `keep-a-changelog`. The entries of a published release stay as they are.
 *
 * @property lastUncheckedRelease the last release whose sections and lines the check skips, or null for none
 */
class ChangelogSettings(
    val lastUncheckedRelease: String? = null
) {
    companion object {
        /** The sections of Keep a Changelog 1.1.0 in their order. */
        val KEEP_A_CHANGELOG = listOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")

        /** A number, parts after `.`, `-`, or `_`, and build metadata, as in `1.0.0-rc.1` and `2026-11_rev1`. */
        const val VERSION_PATTERN = """\d+(?:[._-][0-9A-Za-z]+)*(?:\+[0-9A-Za-z.-]+)?"""
    }
}

/**
 * @property template the path of the template, relative to the root of the repository, in the folder of the records
 * @property minOptions the minimum number of considered options
 * @property maxOptions the maximum number of considered options, or null for no limit
 */
class AdrSettings(
    val template: String,
    val minOptions: Int = 0,
    val maxOptions: Int? = null
) {
    private val folder = template.substringBeforeLast('/', "")

    /** Whether [path] names a record: a file in the folder of the template whose name starts with a digit. */
    fun isRecord(path: String): Boolean =
        path != template &&
            path.substringBeforeLast('/', "") == folder &&
            path.substringAfterLast('/').firstOrNull()?.isDigit() == true

    companion object {
        /** A number of three or more digits and words in kebab case, as in `001-name.md` and `0001-name.md`. */
        const val FILE_NAME = """\d{3,}-[a-z0-9]+(?:-[a-z0-9]+)*\.md"""
    }
}
