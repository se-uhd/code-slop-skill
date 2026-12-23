package de.seuhd.codeslop.cli.checks.markdown

/** The lines of a Markdown file, split into front matter, code blocks, tables, and prose. */
class MarkdownLines(
    private val lines: List<String>
) {
    private val frontMatterEnd =
        if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0

    /** Returns the index and the text of each line outside the front matter, code blocks, tables, and link targets. */
    fun prose(): List<Pair<Int, String>> =
        text().filter { (_, line) -> !line.trimStart().startsWith("|") && !LINK_TARGET.matches(line) }

    /** Returns the index and text of each line outside the front matter and the fenced code blocks, tables included. */
    fun text(): List<Pair<Int, String>> {
        var inCode = false
        return lines.withIndex().mapNotNull { (index, line) ->
            val fence = line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")
            if (fence) inCode = !inCode
            if (index < frontMatterEnd || fence || inCode) null else index to line
        }
    }

    companion object {
        val LINK_TARGET = Regex("""^\[[^]]+]: \S+$""")

        /** Splits [text] into lines as `File.readLines` of Kotlin does, which the Gradle tasks used. */
        fun split(text: String): List<String> = text.lines().let { if (it.last().isEmpty()) it.dropLast(1) else it }
    }
}
