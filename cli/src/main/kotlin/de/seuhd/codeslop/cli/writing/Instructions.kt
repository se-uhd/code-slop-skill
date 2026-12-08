package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.Glob

/**
 * The files of the kind [TextKind.INSTRUCTION], whose text tells an agent or a person what to do. These are a skill and
 * the files of its `references/`, `AGENTS.md`, `CLAUDE.md`, and the files of `.claude/rules/`, `.claude/agents/`, and
 * `.claude/commands/`. The prose fields of the rules and the groups of a catalog in `rules/<catalog>.toml` count too.
 */
object Instructions {
    private val MARKDOWN =
        listOf(
            "SKILL.md",
            "AGENTS.md",
            "CLAUDE.md",
            "**/skills/*/references/**.md",
            "**/.claude/rules/**.md",
            "**/.claude/agents/**.md",
            "**/.claude/commands/**.md"
        ).map(::Glob)
    private val CATALOG = Glob("**/rules/*.toml")
    private val ENTRIES = setOf("rule", "group")
    private val FIELDS =
        setOf(
            "title",
            "principle",
            "rationale",
            "fix",
            "exemption",
            "judgment",
            "detection-reason",
            "candidate-reason",
            "evidence"
        )
    private val TABLE = Regex("""^\s*\[(\[?)\s*([\w.-]+)\s*]]?\s*(?:#.*)?$""")
    private val FIELD = Regex("^([\\w-]+)\\s*=\\s*(\"\"\"|'''|\"|')(.*)$")
    private val ESCAPE_OR_QUOTE = Regex("""\\.|"""")
    private const val BACKSLASH = '\\'

    /** Whether the file at [path] holds instructions. */
    fun covers(path: String): Boolean = catalog(path) || MARKDOWN.any { it.matches(path) }

    /** Whether the file at [path] is a catalog of rules, whose prose fields are instructions. */
    fun catalog(path: String): Boolean = CATALOG.matches(path)

    /**
     * The passages of the instructions in [text], the file at [path]. A catalog gives one passage for each prose field
     * of a rule or a group, such as `principle`, at the line of its text. Each line of a string that spans lines is a
     * line of the passage. Any other file gives the blocks of its Markdown.
     */
    fun passages(
        path: String,
        text: String
    ): List<Passage> =
        if (catalog(path)) {
            fields(path, text.lines())
        } else {
            Sources.markdown(path, MarkdownLines.split(text)).map { it.copy(kind = TextKind.INSTRUCTION) }
        }

    private fun fields(
        path: String,
        lines: List<String>
    ): List<Passage> {
        val passages = mutableListOf<Passage>()
        var entry = false
        var index = 0
        while (index < lines.size) {
            val table = TABLE.matchEntire(lines[index])
            val field = FIELD.matchEntire(lines[index])
            if (table != null) {
                entry = table.groupValues[1].isNotEmpty() && table.groupValues[2] in ENTRIES
            } else if (field != null) {
                val value = Value.read(lines, index, field.groupValues[2], field.groupValues[3])
                if (entry && field.groupValues[1] in FIELDS) {
                    passages += Passage(TextKind.INSTRUCTION, path, value.first + 1, value.lines)
                }
                index = value.last
            }
            index++
        }
        return passages.filter { passage -> passage.lines.any { it.isNotBlank() } }
    }

    private class Value(
        val first: Int,
        val lines: List<String>,
        val last: Int
    ) {
        companion object {
            fun read(
                lines: List<String>,
                start: Int,
                delimiter: String,
                rest: String
            ): Value {
                val parts = mutableListOf<String>()
                var index = start
                var line = rest
                var end = closing(line, delimiter)
                while (end < 0 && delimiter.length > 1 && index < lines.lastIndex) {
                    val part = if (continued(line, delimiter)) line.trimEnd().dropLast(1).trimEnd() else line
                    parts += text(part, delimiter)
                    index++
                    line = lines[index]
                    end = closing(line, delimiter)
                }
                parts += text(if (end >= 0) line.substring(0, end) else line, delimiter)
                val blankStart = parts.first().isEmpty()
                val text = (if (blankStart) parts.drop(1) else parts).dropLastWhile { it.isEmpty() }
                return Value(if (blankStart) start + 1 else start, text, index)
            }

            private fun closing(
                line: String,
                delimiter: String
            ): Int {
                var index = 0
                while (index < line.length) {
                    when {
                        line[index] == BACKSLASH && basic(delimiter) -> index += 2
                        line.startsWith(delimiter, index) -> return index
                        else -> index++
                    }
                }
                return -1
            }

            private fun basic(delimiter: String): Boolean = delimiter.first() == '"'

            private fun continued(
                line: String,
                delimiter: String
            ): Boolean = basic(delimiter) && line.trimEnd().takeLastWhile { it == BACKSLASH }.length % 2 == 1

            private fun text(
                part: String,
                delimiter: String
            ): String {
                if (!basic(delimiter)) return part
                val quoted = ESCAPE_OR_QUOTE.replace(part) { if (it.value == "\"") "\\\"" else it.value }
                return runCatching { Toml.parse("v = \"$quoted\"")["v"] as String }.getOrDefault(part)
            }
        }
    }
}
