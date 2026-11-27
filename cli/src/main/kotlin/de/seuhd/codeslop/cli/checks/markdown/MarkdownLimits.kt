package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.Violation
import org.yaml.snakeyaml.Yaml
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/**
 * The limits of a limits file such as `config/markdown/limits.yml`: the line length of the prose and an entry for each
 * group of Markdown files.
 *
 * @property name the path of the limits file, which the messages name
 * @property maxLinesAdvice the advice after the message of a file with too many lines
 */
class MarkdownLimits(
    val lineLength: Int,
    private val entries: List<MarkdownEntry>,
    private val name: String,
    private val maxLinesAdvice: String,
    private val compatibility: Compatibility = Compatibility()
) {
    /** @param files the lines of each Markdown file by its path relative to the root of the repository */
    fun check(files: Map<String, List<String>>): List<Violation> {
        val adrs = files.keys.filter { path -> entryFor(path)?.adr != null }.toSet()
        return files.toSortedMap().flatMap { (path, lines) ->
            val entry = entryFor(path)
            if (entry == null) {
                listOf(Violation(path, null, "no entry of $name lists this file. Add the text to a listed file."))
            } else {
                (if (entry.lineLength) checkLineLength(path, lines) else emptyList()) +
                    checkEntry(path, lines, entry, files) + checkAdr(path, lines, entry, files, adrs)
            }
        } + checkTogether(files) + AdrStructure.checkNumbering(adrs)
    }

    /** The lines of the files of each entry with `maxLinesTogether`, which names the files as `A and B`. */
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

    /** The ADR template of the entry that lists [path], or null when the entry checks no ADR. */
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

    /** Whether [line] has two words, so that a break between them can shorten it. */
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
                files.filterKeys { it.startsWith(RULES) && !MarkdownLines(files.getValue(it)).scoped() }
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
        /** The folder of the rule files, whose files without `paths` load with an entry of `includeUnscopedRules`. */
        const val RULES = ".claude/rules/"

        private val TWO_WORDS = Regex("""\S\s+\S""")

        const val DEFAULT_MAX_LINES_ADVICE =
            "Move text verbatim to a file that a path-scoped rule or a document in doc/ holds, and never shorten " +
                "text to meet the limit."

        /**
         * Reads a limits file. An entry of the changelog is either `changelog: true` with `maxBulletLines`, or a map
         * with `maxBulletLines` and `lastReleaseBeforeCap`.
         *
         * @param text the YAML of the limits file
         */
        @Suppress("UNCHECKED_CAST")
        fun parse(
            text: String,
            name: String,
            maxLinesAdvice: String = DEFAULT_MAX_LINES_ADVICE,
            compatibility: Compatibility = Compatibility()
        ): MarkdownLimits {
            val root = Yaml().load<Map<String, Any?>>(text)
            val entries =
                (root["files"] as List<Map<String, Any?>>).map {
                    MarkdownEntry(
                        path = it["path"] as String?,
                        glob = it["glob"] as String?,
                        maxLines = it["maxLines"] as Int?,
                        maxSectionLines = it["maxSectionLines"] as Int?,
                        includeUnscopedRules = it["includeUnscopedRules"] as Boolean? ?: false,
                        changelog =
                            changelog(it["changelog"], it["maxBulletLines"] as Int?)?.copy(
                                blankLineEndsBullet = compatibility.blankLineEndsBullet
                            ),
                        adr =
                            (it["adr"] as Map<String, Any?>?)?.let(::adr)?.let { adr ->
                                adr.copy(
                                    bullets = compatibility.adrBullets ?: adr.bullets,
                                    statusMessage = compatibility.adrStatusMessage
                                )
                            },
                        source = it["source"] as String? ?: error("An entry of $name has no source."),
                        maxLinesTogether = it["maxLinesTogether"] as Int?,
                        lineLength = it["lineLength"] != false
                    )
                }
            return MarkdownLimits(root["lineLength"] as Int, entries, name, maxLinesAdvice, compatibility)
        }

        private fun changelog(
            value: Any?,
            maxBulletLines: Int?
        ): ChangelogSettings? =
            when (value) {
                true -> {
                    ChangelogSettings(maxBulletLines ?: 2, null)
                }

                is Map<*, *> -> {
                    ChangelogSettings(
                        maxBulletLines = value["maxBulletLines"] as Int? ?: 0,
                        lastReleaseBeforeCap = text(value["lastReleaseBeforeCap"]),
                        sections =
                            (value["sections"] as List<*>?)?.map { it.toString() }
                                ?: ChangelogSettings.KEEP_A_CHANGELOG,
                        anyOrder = value["sectionOrder"] == "any",
                        recordDate = text(value["recordDate"]),
                        versionText = value["versionText"] == true,
                        maxBulletSentences = value["maxBulletSentences"] as Int?,
                        sentencesAfter = text(value["sentencesAfter"]),
                        sentencesInFirstLine = value["sentencesInFirstLine"] == true
                    )
                }

                else -> {
                    null
                }
            }

        /** A version or a date of the limits file, which YAML reads as a date when it has no quotes. */
        private fun text(value: Any?): String? =
            when (value) {
                null -> null
                is Date -> SimpleDateFormat("yyyy-MM-dd").apply { timeZone = TimeZone.getTimeZone("UTC") }.format(value)
                else -> value.toString()
            }

        @Suppress("UNCHECKED_CAST")
        private fun adr(value: Map<String, Any?>): AdrSettings =
            AdrSettings(
                template = value["template"] as String,
                minOptions = value["minOptions"] as Int,
                maxOptions = value["maxOptions"] as Int?,
                maxSectionLines = (value["maxSectionLines"] as Map<String, Int>?).orEmpty()
            )
    }
}

/**
 * The settings of `[markdown]` that keep the behavior of a repository whose old check differed from the defaults: a
 * blank line that ends a bullet of the changelog, the bullet markers of an ADR, the message of an invalid status, the
 * lines before the first heading as a section, and long lines of a single word, such as a link, that no wrap shortens.
 */
data class Compatibility(
    val blankLineEndsBullet: Boolean = false,
    val adrBullets: List<String>? = null,
    val adrStatusMessage: String? = null,
    val prefaceSection: Boolean = false,
    val skipSingleWords: Boolean = false
)
