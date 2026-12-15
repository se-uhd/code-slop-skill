package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.error.YAMLException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/**
 * The limits of a limits file such as `config/markdown/limits.yml`: the line length of the prose and an entry for each
 * group of Markdown files.
 *
 * @property name the path of the limits file, which the messages name
 * @property maxLinesAdvice the advice after the message of a file with too many lines
 * @property rules the folder of rule files, whose files without `paths` an entry with `includeUnscopedRules` counts
 */
class MarkdownLimits(
    val lineLength: Int,
    private val entries: List<MarkdownEntry>,
    private val name: String,
    private val maxLinesAdvice: String,
    private val compatibility: Compatibility = Compatibility(),
    private val rules: String = RuleIndex.FOLDER
) {
    /** @param files the lines of each Markdown file by its path relative to the root of the repository */
    fun check(files: Map<String, List<String>>): List<Violation> {
        val adrs = files.keys.filter { path -> entryFor(path)?.adr != null }.toSet()
        return buildList {
            addAll(
                files.toSortedMap().flatMap { (path, lines) ->
                    val entry = entryFor(path)
                    if (entry == null) {
                        listOf(
                            Violation(path, null, "no entry of $name lists this file. Add the text to a listed file.")
                        )
                    } else {
                        buildList {
                            addAll(if (entry.lineLength) checkLineLength(path, lines) else emptyList())
                            addAll(checkEntry(path, lines, entry, files))
                            addAll(checkAdr(path, lines, entry, files, adrs))
                        }
                    }
                }
            )
            addAll(checkTogether(files))
            addAll(AdrStructure.checkNumbering(adrs.filter { entryFor(it)?.adr?.numbered != false }))
        }
    }

    private fun checkTogether(files: Map<String, List<String>>): List<Violation> =
        entries.mapNotNull { entry ->
            val max = entry.maxLinesTogether ?: return@mapNotNull null
            val named = files.keys.filter { entry.matches(it) }.sorted()
            val total = named.sumOf { files.getValue(it).size }
            if (total > max) {
                Violation(
                    named.joinToString(" and "),
                    null,
                    "$total lines, more than $max (${entry.source}). $maxLinesAdvice"
                )
            } else {
                null
            }
        }

    /** Whether an entry with `includeUnscopedRules` lists [path]. */
    fun includesUnscopedRules(path: String): Boolean = entryFor(path)?.includeUnscopedRules == true

    /** The ADR template of the entry that lists [path], or null when the entry does not check an ADR. */
    fun templateOf(path: String): String? = entryFor(path)?.adr?.template

    private fun entryFor(path: String): MarkdownEntry? = entries.firstOrNull { it.matches(path) }

    private fun checkAdr(
        path: String,
        lines: List<String>,
        entry: MarkdownEntry,
        files: Map<String, List<String>>,
        adrs: Set<String>
    ): List<Violation> {
        val adr = entry.adr ?: return emptyList()
        val template = files[adr.template] ?: error("$name names the missing template ${adr.template}.")
        return AdrStructure(template, adr, entry.source).check(path, lines, adrs)
    }

    private fun checkLineLength(
        path: String,
        lines: List<String>
    ): List<Violation> =
        MarkdownLines(lines)
            .prose()
            .filter { (_, line) -> line.length > lineLength && (!compatibility.skipSingleWords || words(line)) }
            .map { (index, line) ->
                Violation(path, index + 1, "the line has ${line.length} characters, more than $lineLength. Wrap it.")
            }

    private fun words(line: String): Boolean = TWO_WORDS.containsMatchIn(line.trim())

    private fun checkEntry(
        path: String,
        lines: List<String>,
        entry: MarkdownEntry,
        files: Map<String, List<String>>
    ): List<Violation> {
        val violations = mutableListOf<Violation>()
        val unscoped =
            if (entry.includeUnscopedRules) {
                files.filterKeys { it.startsWith(rules) && !MarkdownLines(files.getValue(it)).scoped() }
            } else {
                emptyMap()
            }
        val total = lines.size + unscoped.values.sumOf { it.size }
        entry.maxLines?.takeIf { total > it }?.let { max ->
            val counted = if (unscoped.isEmpty()) "" else " with ${unscoped.keys.joinToString()}"
            violations +=
                Violation(path, null, "$total lines$counted, more than $max (${entry.source}). $maxLinesAdvice")
        }
        entry.maxSectionLines?.let { max ->
            val sections = MarkdownLines(lines).sections(compatibility.prefaceSection)
            sections.filter { it.second > max }.forEach { (heading, size) ->
                violations +=
                    Violation(
                        path,
                        maxOf(heading + 1, 1),
                        "the section has $size lines, more than $max (${entry.source})."
                    )
            }
        }
        entry.changelog?.let { violations += ChangelogStructure(it, entry.source).check(path, lines) }
        return violations
    }

    companion object {
        private val TWO_WORDS = Regex("""\S\s+\S""")

        /** The line length of `short-prose-lines` when the limits file sets none. */
        const val DEFAULT_LINE_LENGTH = 120

        const val DEFAULT_MAX_LINES_ADVICE =
            "Move text verbatim into a path-scoped rule or into a document that the file links, and never shorten " +
                "text to meet the limit."

        /**
         * Reads a limits file. An entry of the changelog is either `changelog: true` with `maxBulletLines`, or a map
         * with `maxBulletLines` and `lastReleaseBeforeCap`.
         *
         * @param text the YAML of the limits file
         * @throws IllegalArgumentException for a file that is not YAML, or a key that is missing or has the wrong type
         */
        fun parse(
            text: String,
            name: String,
            maxLinesAdvice: String = DEFAULT_MAX_LINES_ADVICE,
            compatibility: Compatibility = Compatibility(),
            rules: String = RuleIndex.FOLDER
        ): MarkdownLimits {
            val root = requireNotNull(load(text, name) as? Map<*, *>) { "$name has no files." }
            val files = requireNotNull(root.typed<List<*>>("files", name)) { "$name has no files." }
            val entries =
                files.mapIndexed { index, value ->
                    val where = "$name, entry ${index + 1} of files"
                    val entry = requireNotNull(value as? Map<*, *>) { "$where is not a mapping." }
                    MarkdownEntry(
                        path = entry.typed("path", where),
                        glob = entry.typed("glob", where),
                        maxLines = entry.typed("maxLines", where),
                        maxSectionLines = entry.typed("maxSectionLines", where),
                        includeUnscopedRules = entry.typed("includeUnscopedRules", where) ?: false,
                        changelog =
                            changelog(entry["changelog"], entry.typed("maxBulletLines", where), where)?.copy(
                                blankLineEndsBullet = compatibility.blankLineEndsBullet
                            ),
                        adr =
                            entry.typed<Map<*, *>>("adr", where)?.let { adr(it, "$where, adr") }?.let { adr ->
                                adr.copy(
                                    bullets = compatibility.adrBullets ?: adr.bullets,
                                    statusMessage = compatibility.adrStatusMessage
                                )
                            },
                        source = entry.typed<String>("source", where) ?: error("An entry of $name has no source."),
                        maxLinesTogether = entry.typed("maxLinesTogether", where),
                        lineLength = entry["lineLength"] != false
                    )
                }
            val lineLength = root.typed<Int>("lineLength", name) ?: DEFAULT_LINE_LENGTH
            return MarkdownLimits(lineLength, entries, name, maxLinesAdvice, compatibility, rules)
        }

        private fun load(
            text: String,
            name: String
        ): Any? =
            try {
                Yaml().load<Any?>(text)
            } catch (e: YAMLException) {
                throw IllegalArgumentException("$name is not valid YAML: ${e.message?.lineSequence()?.first()}", e)
            }

        private inline fun <reified T> Map<*, *>.typed(
            key: String,
            where: String
        ): T? =
            when (val value = this[key]) {
                null -> null
                is T -> value
                else -> throw IllegalArgumentException("$where: $key is \"$value\", a value of the wrong type.")
            }

        private fun changelog(
            value: Any?,
            maxBulletLines: Int?,
            where: String
        ): ChangelogSettings? =
            when (value) {
                true -> {
                    ChangelogSettings(maxBulletLines ?: 2, null)
                }

                is Map<*, *> -> {
                    ChangelogSettings(
                        maxBulletLines = value.typed("maxBulletLines", "$where, changelog") ?: 0,
                        lastReleaseBeforeCap = text(value["lastReleaseBeforeCap"]),
                        sections =
                            value.typed<List<*>>("sections", "$where, changelog")?.map { it.toString() }
                                ?: ChangelogSettings.KEEP_A_CHANGELOG,
                        anyOrder = value["sectionOrder"] == "any",
                        recordDate = text(value["recordDate"]),
                        versionText = value["versionText"] == true,
                        maxBulletSentences = value.typed("maxBulletSentences", "$where, changelog"),
                        sentencesAfter = text(value["sentencesAfter"]),
                        sentencesInFirstLine = value["sentencesInFirstLine"] == true,
                        versionPattern =
                            pattern(
                                value.typed("versionPattern", "$where, changelog"),
                                "versionPattern",
                                "$where, changelog"
                            )
                                ?: ChangelogSettings.VERSION_PATTERN
                    )
                }

                else -> {
                    null
                }
            }

        private fun pattern(
            value: String?,
            key: String,
            where: String
        ): String? =
            value?.also {
                try {
                    Regex(it)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "$where: $key is no valid pattern: ${e.message?.lineSequence()?.first()}",
                        e
                    )
                }
            }

        private fun text(value: Any?): String? =
            when (value) {
                null -> null
                is Date -> SimpleDateFormat("yyyy-MM-dd").apply { timeZone = TimeZone.getTimeZone("UTC") }.format(value)
                else -> value.toString()
            }

        private fun adr(
            value: Map<*, *>,
            where: String
        ): AdrSettings =
            AdrSettings(
                template = value.typed("template", where) ?: throw IllegalArgumentException("$where has no template."),
                minOptions = value.typed("minOptions", where) ?: 0,
                maxOptions = value.typed("maxOptions", where),
                maxSectionLines = sections(value.typed("maxSectionLines", where), "$where, maxSectionLines"),
                fileName = pattern(value.typed("fileName", where), "fileName", where) ?: AdrSettings.FILE_NAME,
                numbered = value.typed("numbered", where) ?: true
            )

        private fun sections(
            value: Map<*, *>?,
            where: String
        ): Map<String, Int> =
            value.orEmpty().entries.associate { (section, lines) ->
                val limit = lines as? Int ?: throw IllegalArgumentException("$where: $section is \"$lines\".")
                section.toString() to limit
            }
    }
}

/**
 * The settings of `[markdown]` that keep the behavior of the old check of a repository where it differed from the
 * defaults. They cover a blank line that ends a changelog bullet, the bullet markers of an ADR, and the message of an
 * invalid status. They also cover the lines before the first heading as a section, and long lines of a single word.
 */
data class Compatibility(
    val blankLineEndsBullet: Boolean = false,
    val adrBullets: List<String>? = null,
    val adrStatusMessage: String? = null,
    val prefaceSection: Boolean = false,
    val skipSingleWords: Boolean = false
)
