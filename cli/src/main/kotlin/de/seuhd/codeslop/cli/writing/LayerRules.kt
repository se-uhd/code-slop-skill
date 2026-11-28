package de.seuhd.codeslop.cli.writing

/**
 * A rule of a layer file of the writing rules of ai-slop, such as `G.plain-words` of `rules-general.md`.
 *
 * @property text the text after the title and the ID, followed by the lines that belong to the rule, such as a table
 */
data class LayerRule(
    val id: String,
    val title: String,
    val section: String,
    val text: List<String>
)

/**
 * Reads the rules of a layer file of ai-slop. A rule starts with its title in bold and its ID in a code span, as a
 * paragraph or a list item, and the lines up to the next rule or heading belong to it. The self-check of a layer
 * restates its rules, so its section is left out, as the export of ai-slop does.
 */
object LayerRules {
    private val START = Regex("""^\s*(?:- )?\*\*(.+?)\*\* \(`([A-Z]\.[a-z0-9-]+)`\)\.(?: (.*))?$""")

    fun parse(text: String): List<LayerRule> {
        val rules = mutableListOf<LayerRule>()
        var section = ""
        var open: LayerRule? = null

        fun close() {
            open?.let { rules += it.copy(text = it.text.dropLastWhile(String::isBlank)) }
            open = null
        }
        for (line in text.lines()) {
            val start = START.matchEntire(line)
            if (line.startsWith("#")) {
                close()
                if (line.startsWith("## ")) section = line.removePrefix("## ").trim()
            } else if (start != null && !section.startsWith(SELF_CHECK)) {
                close()
                val (title, id, first) = start.destructured
                open = LayerRule(id, title, section, listOf(first))
            } else {
                open = open?.let { it.copy(text = it.text + line) }
            }
        }
        close()
        return rules
    }

    private const val SELF_CHECK = "Self-check"
}
