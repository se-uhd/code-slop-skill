package de.seuhd.codeslop.cli.glossary

/**
 * A `GLOSSARY.md` in the format of `rules/ai-slop/glossary-format.md`: the scope paragraph, the concept tables with
 * the columns Term, Definition, Code, and Source, and the table of vocabulary to avoid. Older formats are read where
 * their tables have the same first columns.
 */
class Glossary(
    val path: String,
    text: String
) {
    /** A row of a concept table: the preferred [term] with its [variants], and the line of the row. */
    data class Concept(
        val term: String,
        val variants: List<String>,
        val definition: String,
        val code: List<String>,
        val source: String,
        val section: String,
        val line: Int
    ) {
        val names: List<String> get() = listOf(term) + variants
    }

    /** A row of the table of vocabulary to avoid: the avoided [words], the text to use [instead], and the [scope]. */
    data class Avoided(
        val words: List<String>,
        val instead: String,
        val scope: String,
        val line: Int
    )

    private val lines = text.lines()
    val concepts: List<Concept>
    val avoided: List<Avoided>

    /** The paragraph between the title and the first section, which names what the glossary covers and skips. */
    val scope: String =
        lines
            .dropWhile { !it.startsWith("# ") }
            .drop(1)
            .takeWhile { !it.startsWith("## ") }
            .joinToString(" ")
            .trim()

    init {
        val concepts = mutableListOf<Concept>()
        val avoided = mutableListOf<Avoided>()
        var section = ""
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.startsWith("## ")) section = line.removePrefix("## ").trim()
            val header = cells(line)
            if (header != null && lines.getOrNull(index + 1)?.let(::separator) == true) {
                val rows = mutableListOf<Pair<Int, List<String>>>()
                index += 2
                while (index < lines.size) {
                    val row = cells(lines[index]) ?: break
                    rows += index + 1 to row
                    index++
                }
                table(header, rows, section, concepts, avoided)
            } else {
                index++
            }
        }
        this.concepts = concepts
        this.avoided = avoided
    }

    /** Every name of every concept, in lowercase. */
    val terms: Set<String> by lazy { concepts.flatMap { it.names }.map { it.lowercase() }.toSet() }

    private fun table(
        header: List<String>,
        rows: List<Pair<Int, List<String>>>,
        section: String,
        concepts: MutableList<Concept>,
        avoided: MutableList<Avoided>
    ) {
        val first = header.first().lowercase()
        when {
            first == "term" -> {
                val column = { name: String -> header.indexOfFirst { it.equals(name, ignoreCase = true) } }
                rows.forEach { (line, cells) ->
                    val (term, variants) = names(cells[0])
                    concepts +=
                        Concept(
                            term = term,
                            variants = variants,
                            definition = cells.getOrNull(column("Definition")).orEmpty(),
                            code =
                                CODE
                                    .findAll(
                                        cells.getOrNull(column("Code")).orEmpty()
                                    ).map { it.groupValues[1] }
                                    .toList(),
                            source = cells.getOrNull(column("Source")).orEmpty(),
                            section = section,
                            line = line
                        )
                }
            }

            AVOID_HEADERS.any { first.startsWith(it) } -> {
                val instead = header.indexOfFirst { cell -> INSTEAD_HEADERS.any { cell.lowercase().contains(it) } }
                val column = if (instead > 0) instead else 1
                rows.forEach { (line, cells) ->
                    val scope = cells.filterIndexed { i, _ -> i != 0 && i != column }.joinToString(" ").trim()
                    avoided += Avoided(words(cells[0]), cells.getOrNull(column).orEmpty(), scope, line)
                }
            }
        }
    }

    companion object {
        /** The words of a scope that limit a row to one spelling of capitals. */
        val CASE = Regex("""capital|lowercase|uppercase|\bcase\b""", RegexOption.IGNORE_CASE)
        private val CODE = Regex("`([^`]+)`")
        private val AVOID_HEADERS = listOf("avoid", "do not use", "retired", "draft wording", "original wording")
        private val INSTEAD_HEADERS = listOf("instead", "treatment", "replacement", "preferred")
        private val SEPARATOR = Regex("""^\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)*\|?\s*$""")

        /** The cells of a row of a Markdown table, or null when [line] is no row. */
        fun cells(line: String): List<String>? {
            val trimmed = line.trim()
            if (!trimmed.startsWith("|")) return null
            val inner = trimmed.removePrefix("|").removeSuffix("|")
            return inner.split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }
        }

        private fun separator(line: String): Boolean = SEPARATOR.matches(line.trim())

        /** The preferred term of a Term cell and its variants in parentheses or after a slash. */
        fun names(cell: String): Pair<String, List<String>> {
            val plain = cell.replace("*", "").replace("`", "").trim()
            val variants = Regex("""\(([^)]*)\)""").findAll(plain).flatMap { it.groupValues[1].split(',', ';') }
            val main =
                plain
                    .replace(Regex("""\([^)]*\)"""), "")
                    .split('/')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            val all = (main + variants.map { it.trim() }).filter { it.isNotEmpty() }
            return (all.firstOrNull() ?: plain) to all.drop(1)
        }

        /** The words of an Avoid cell: plain words separated by commas, without emphasis, code, or parentheticals. */
        fun words(cell: String): List<String> =
            cell
                .replace("*", "")
                .replace("`", "")
                .replace(Regex("""\([^)]*\)"""), "")
                .split(Regex(""",|;|/| or """))
                .map { it.trim().trim('"') }
                .filter { it.isNotEmpty() }
    }
}
