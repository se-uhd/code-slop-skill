package de.seuhd.codeslop.cli.writing

/**
 * A rule in a layer file of the ai-slop writing rules, such as `G.plain-words` in `rules-general.md`.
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
 * Reads the rules in a layer file of ai-slop. A rule is a paragraph or a list item that starts with its title in bold
 * and its ID in a code span, and it runs up to the next rule or heading. The parser skips the self-check section, which
 * restates the rules of the layer, as the ai-slop export does.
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
