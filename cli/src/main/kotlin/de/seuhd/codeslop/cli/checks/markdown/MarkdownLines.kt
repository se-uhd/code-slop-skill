package de.seuhd.codeslop.cli.checks.markdown

/** The lines of a Markdown file, split into front matter, code blocks, tables, and prose. */
class MarkdownLines(
    private val lines: List<String>
) {
    private val frontMatterEnd =
        if (lines.firstOrNull() == "---") lines.drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0

    /** Returns whether the front matter names `paths`, so that an agent loads the file only for these paths. */
    fun scoped(): Boolean = lines.take(frontMatterEnd).any { it.startsWith("paths:") }

    /** Returns the index and the text of each line outside the front matter, code blocks, tables, and link targets. */
    fun prose(): List<Pair<Int, String>> =
        text().filter { (_, line) -> !line.trimStart().startsWith("|") && !LINK_TARGET.matches(line) }

    /** Returns the index and the text of each line outside the front matter and code blocks, with the tables. */
    fun text(): List<Pair<Int, String>> {
        var inCode = false
        return lines.withIndex().mapNotNull { (index, line) ->
            val fence = line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")
            if (fence) inCode = !inCode
            if (index < frontMatterEnd || fence || inCode) null else index to line
        }
    }

    /**
     * Returns the index of each heading with the number of lines up to the next heading, and with [preface] first the
     * lines before the first heading as a section with the index -1.
     */
    fun sections(preface: Boolean = false): List<Pair<Int, Int>> {
        val headings =
            (if (preface) listOf(-1) else emptyList()) +
                prose().filter { (_, line) -> line.startsWith("#") }.map { it.first }
        val ends = headings.drop(1) + lines.size
        return headings.zip(ends) { heading, end -> heading to end - heading - 1 }
    }

    companion object {
        val LINK_TARGET = Regex("""^\[[^]]+]: \S+$""")

        /** Splits [text] into lines as `File.readLines` of Kotlin does, which the Gradle tasks used. */
        fun split(text: String): List<String> = text.lines().let { if (it.last().isEmpty()) it.dropLast(1) else it }
    }
}
