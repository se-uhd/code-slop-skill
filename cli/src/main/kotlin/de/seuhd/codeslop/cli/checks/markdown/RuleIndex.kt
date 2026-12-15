package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.config.Config
import org.yaml.snakeyaml.Yaml
import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * The generated lists of agent rule files in files such as `CLAUDE.md` and `AGENTS.md`, built from the front matter
 * (`description` and `paths`) of each rule file. A list stands between the marker lines of the settings, which by
 * default name the command and the folder. A list target gets one bullet per rule, wrapped at the line length, and a
 * table target gets a table with the paths.
 */
class RuleIndex(
    rules: Map<String, List<String>>,
    private val settings: RuleIndexSettings,
    private val lineLength: Int
) {
    private val rules =
        rules.toSortedMap().map { (name, lines) ->
            require(lines.firstOrNull() == "---") { "${settings.folder}$name has no front matter." }
            val frontMatter = lines.drop(1).takeWhile { it != "---" }.joinToString("\n")
            val yaml = Yaml().load<Map<String, Any?>>(frontMatter).orEmpty()
            Rule(
                name = name,
                description = yaml["description"] as String? ?: error("${settings.folder}$name has no description."),
                paths =
                    (yaml["paths"] as List<*>?)?.map { it.toString() } ?: error("${settings.folder}$name has no paths.")
            )
        }

    /** Returns [text] of the file [target] with the generated list in place of the lines between the marker lines. */
    fun render(
        target: String,
        text: String
    ): String {
        val start = text.indexOf(settings.begin)
        val end = text.indexOf(settings.end)
        require(start in 0..<end) { "$target has no lines ${settings.begin} and ${settings.end}." }
        val list =
            if (target in settings.tables) {
                table(
                    listOf("Rule file", "Read it before you change", "Content"),
                    rules.map {
                        listOf(
                            "`${settings.folder}${it.name}`",
                            it.paths.joinToString { p ->
                                "`$p`"
                            },
                            it.description
                        )
                    }
                )
            } else {
                rules.flatMap { wrap("- `${it.name}`: ${it.description}") }
            }
        val gap = if (settings.blankLines) "\n\n" else "\n"
        return text.substring(0, start) + settings.begin + gap + list.joinToString("\n") + gap + text.substring(end)
    }

    /**
     * Returns the rule file and a message for each path in a rule that matches none of the [files] of the repository,
     * except the paths in `absent-paths`. A `**` segment matches any number of directories, and a path without `/`
     * matches a file in the root only.
     */
    fun unmatched(files: List<String>): List<Pair<String, String>> {
        val split = files.map { it.split('/') }
        return rules.flatMap { rule ->
            rule.paths
                .filter { path -> path !in settings.absentPaths && split.none { matches(path.split('/'), it) } }
                .map { "${settings.folder}${rule.name}" to "the path \"$it\" does not match a file." }
        }
    }

    private fun matches(
        pattern: List<String>,
        file: List<String>
    ): Boolean =
        when {
            pattern.isEmpty() -> file.isEmpty()
            pattern[0] == "**" -> (0..file.size).any { matches(pattern.drop(1), file.drop(it)) }
            file.isEmpty() -> false
            else -> segment(pattern[0], file[0]) && matches(pattern.drop(1), file.drop(1))
        }

    private fun segment(
        pattern: String,
        name: String
    ): Boolean = FileSystems.getDefault().getPathMatcher("glob:$pattern").matches(Path.of(name))

    private fun table(
        header: List<String>,
        rows: List<List<String>>
    ): List<String> {
        if (!settings.alignedTable) {
            val separator = if (settings.spacedTable) "| --- | --- | --- |" else "|---|---|---|"
            return listOf(header.joinToString(" | ", "| ", " |"), separator) +
                rows.map { it.joinToString(" | ", "| ", " |") }
        }
        val widths = header.indices.map { column -> (rows + listOf(header)).maxOf { it[column].length } }
        val line = { cells: List<String> ->
            cells.indices.joinToString(" | ", "| ", " |") { cells[it].padEnd(widths[it]) }
        }
        return listOf(line(header), line(widths.map { "-".repeat(it) })) + rows.map(line)
    }

    private fun wrap(text: String): List<String> =
        text.split(" ").fold(listOf()) { lines, word ->
            val last = lines.lastOrNull()
            when {
                last == null -> listOf(word)
                last.length + 1 + word.length > lineLength -> lines + "  $word"
                else -> lines.dropLast(1) + "$last $word"
            }
        }

    private data class Rule(
        val name: String,
        val description: String,
        val paths: List<String>
    )

    companion object {
        /** The command of code-slop that writes the lists. */
        const val COMMAND = "code-slop check-markdown --fix"

        /** The folder of the rule files of Claude Code. */
        const val FOLDER = ".claude/rules/"
        const val END = "<!-- End of the generated list. -->"

        /** The first marker line of a list that [command] writes from the rule files in [folder]. */
        fun begin(
            command: String,
            folder: String
        ): String = "<!-- Generated by $command from the front matter of $folder*.md. -->"

        /** The first marker line of the default command and folder, as [begin] writes it. */
        const val BEGIN = "<!-- Generated by $COMMAND from the front matter of $FOLDER*.md. -->"
    }
}

/**
 * The settings of [RuleIndex] from the table `[markdown.rule-index]`.
 *
 * @property folder the folder of the rule files, also of `includeUnscopedRules`, with a final slash
 * @property tables the targets that get a table, while every other target gets a list
 * @property alignedTable whether the columns of a table are padded to the same width
 * @property spacedTable whether the separator of a table that is not aligned has spaces, as in `| --- |`
 * @property blankLines whether a blank line separates the list from the marker lines [begin] and [end]
 * @property command the command that writes the lists, which the message of a stale list names
 * @property checkPaths whether each path of a rule must match a file of the repository
 * @property absentPaths the paths of rules that do not have to match a file, such as a file that a tool creates
 */
data class RuleIndexSettings(
    val folder: String,
    val targets: List<String>,
    val tables: List<String>,
    val alignedTable: Boolean,
    val blankLines: Boolean,
    val command: String,
    /** Whether a plain `check-markdown` reports a stale list, or only `check-markdown --only rule-index`. */
    val inLimits: Boolean = true,
    /** The one message of all stale lists, with `{targets}` for their files, or null for one violation per file. */
    val staleMessage: String? = null,
    val begin: String = RuleIndex.begin(command, folder),
    val end: String = RuleIndex.END,
    val spacedTable: Boolean = false,
    val checkPaths: Boolean = false,
    val absentPaths: List<String> = emptyList()
) {
    companion object {
        /** Reads the settings from the table `[markdown.rule-index]` of [config], or returns null without one. */
        fun from(config: Config): RuleIndexSettings? {
            if (config.value("rule-index") !is Map<*, *>) return null
            val settings = config.table("rule-index")
            val folder = folder(config)
            val command = settings.string("command") ?: RuleIndex.COMMAND
            return RuleIndexSettings(
                folder = folder,
                targets = settings.strings("targets") ?: listOf("CLAUDE.md", "AGENTS.md"),
                tables = settings.strings("tables") ?: listOf("AGENTS.md"),
                alignedTable = settings.string("table-style") == "aligned",
                blankLines = settings.bool("blank-lines") ?: false,
                command = command,
                inLimits = settings.bool("in-limits") ?: true,
                staleMessage = settings.string("stale-message"),
                begin = settings.string("begin") ?: RuleIndex.begin(command, folder),
                end = settings.string("end") ?: RuleIndex.END,
                spacedTable = settings.string("table-style") == "spaced",
                checkPaths = settings.bool("check-paths") ?: false,
                absentPaths = settings.strings("absent-paths").orEmpty()
            )
        }

        /** The folder of the rule files from `[markdown.rule-index] folder` of [config], with a final slash. */
        fun folder(config: Config): String = (config.string("rule-index.folder") ?: RuleIndex.FOLDER).trimEnd('/') + "/"
    }
}
