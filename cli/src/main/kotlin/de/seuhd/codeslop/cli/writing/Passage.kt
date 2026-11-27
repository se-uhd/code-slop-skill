package de.seuhd.codeslop.cli.writing

/**
 * A kind of text, as the field `kinds` of a rule of `rules/writing.toml` names it. The files and the commits of a
 * repository hold some kinds. The others are the texts of a session: what an agent posts, such as a pull request, what
 * it hands to a subagent or gets back from one, and what it replies.
 */
enum class TextKind(
    val key: String
) {
    COMMENT("comment"),
    COMMIT("commit"),
    DOC("doc"),
    MESSAGE("message"),
    POST("post"),
    BRIEF("brief"),
    REPORT("report"),
    REPLY("reply");

    /** Whether the text is Markdown outside the files of a repository, whose examples are those of [DOC]. */
    val session: Boolean get() = this == POST || this == BRIEF || this == REPORT || this == REPLY

    companion object {
        fun of(key: String): TextKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * A piece of prose of one [kind], such as a comment group, a block of a Markdown file, a bullet of a commit message,
 * or a message that a program prints. [line] is the line of its first line in the file, or in the commit message.
 */
data class Passage(
    val kind: TextKind,
    val path: String,
    val line: Int,
    val lines: List<String>,
    val role: Role = Role.TEXT
) {
    /**
     * The part of a document that a passage is. A [Role.TITLE] is a heading of the first level. A table row and a
     * quotation hold no sentences of the writer.
     */
    enum class Role { TEXT, TITLE, HEADING, ITEM, TABLE, QUOTE }

    /** Whether the passage is a heading of any level, the title of the document included. */
    val heading: Boolean get() = role == Role.TITLE || role == Role.HEADING

    /** The lines without code spans, links, URLs, and quotations, each replaced by one word, as [Prose.clean] does. */
    val prose: List<String> by lazy { Prose.clean(lines, values = kind == TextKind.MESSAGE) }

    /** The sentences of the passage with their lines. */
    val sentences: List<Sentence> by lazy {
        if (role == Role.TABLE || role == Role.QUOTE) emptyList() else Prose.sentences(prose, line)
    }
}

/** A sentence of a passage, and the line where it starts. [segment] counts the paragraphs and items of the passage. */
data class Sentence(
    val text: String,
    val line: Int,
    val segment: Int
) {
    val words: List<String> get() = text.split(' ').filter { word -> word.any(Char::isLetterOrDigit) }
}

/** The text of a writing rule that a [WritingDetector] found, at a line of a file or of a commit message. */
data class WritingFinding(
    val rule: String,
    val path: String,
    val line: Int,
    val message: String,
    /** Whether a review judges the finding: a finding of a heuristic rule, or of a candidate kind of its rule. */
    val candidate: Boolean = false
) {
    override fun toString(): String = "$path:$line: $message"
}

/** How the detectors read prose: the cleaned lines and the sentences. */
object Prose {
    /** The word that stands for a code span, a link target, a URL, a quotation, or a placeholder of a value. */
    const val PLACEHOLDER = "X"

    private val CODE = Regex("`+[^`]*`+")
    private val LINK = Regex("""\[([^]]*)]\([^)]*\)""")
    private val REFERENCE = Regex("""\{@\w+ [^}]*}|\[[\w.#]+]""")
    private val URL = Regex("""\bhttps?://\S+""")
    private val QUOTATION = Regex(""""[^"]*"""")
    private val VALUE = Regex("""\$\{[^}]*}|\$\w+|%[-+ 0#]*\d*(?:\.\d+)?[a-zA-Z]|\{\d*}""")

    /**
     * [line] with each code span, URL, quotation, and reference of a doc comment replaced by one word, and the text of
     * a link without its target. With [values], a placeholder of a value in a message, such as `%s`, is one word too.
     */
    fun clean(
        line: String,
        values: Boolean = false
    ): String {
        val text =
            line
                .replace(CODE, PLACEHOLDER)
                .replace(LINK, "$1")
                .replace(URL, PLACEHOLDER)
                .replace(REFERENCE, PLACEHOLDER)
                .replace(QUOTATION, PLACEHOLDER)
        return if (values) text.replace(VALUE, PLACEHOLDER) else text
    }

    /**
     * [lines] cleaned as [clean] cleans one line, where a code span or a quotation that a line opens and a later line
     * closes is one word too, on the line that opens it. Each cleaned line stays at the line of its text.
     */
    fun clean(
        lines: List<String>,
        values: Boolean
    ): List<String> {
        val code = carry(lines, '`').map { it.replace(CODE, PLACEHOLDER) }
        return carry(code, '"').map { clean(it, values) }
    }

    /**
     * [lines] with the text of each span of [mark] that crosses a line break replaced by the placeholder. Such a span
     * runs from the last mark of a line with an odd count of marks to the first mark of a later line.
     */
    private fun carry(
        lines: List<String>,
        mark: Char
    ): List<String> {
        var open = false
        return lines.map { line ->
            var text = line
            if (open) {
                val close = text.indexOf(mark)
                text = if (close < 0) "" else text.substring(close + 1)
                open = close < 0
            }
            if (!open && text.count { it == mark } % 2 == 1) {
                text = text.substring(0, text.lastIndexOf(mark)) + PLACEHOLDER
                open = true
            }
            text
        }
    }

    /**
     * The sentences of [lines], which start at [first]. A blank line, a list item, a tag such as `@param`, and the
     * line after one that ends with a colon start a new paragraph. A sentence ends at `.`, `!`, or `?` before a space,
     * except after an abbreviation such as `e.g.`, so that two short sentences never count as one long one.
     */
    fun sentences(
        lines: List<String>,
        first: Int
    ): List<Sentence> {
        val sentences = mutableListOf<Sentence>()
        var segment = 0
        val text = StringBuilder()
        val starts = mutableListOf<Pair<Int, Int>>()

        fun flush() {
            if (text.isNotBlank()) {
                sentences += split(text.toString(), starts, segment)
                segment++
            }
            text.clear()
            starts.clear()
        }
        lines.forEachIndexed { index, raw ->
            val line = raw.trim()
            val breaks =
                line.isEmpty() || ITEM.containsMatchIn(line) || line.startsWith("@") ||
                    lines.getOrNull(index - 1)?.trimEnd()?.endsWith(":") == true
            if (breaks) flush()
            if (line.isNotEmpty()) {
                if (text.isNotEmpty()) text.append(' ')
                starts += text.length to first + index
                text.append(ITEM.replace(line, ""))
            }
        }
        flush()
        return sentences
    }

    private fun split(
        text: String,
        starts: List<Pair<Int, Int>>,
        segment: Int
    ): List<Sentence> {
        var offset = 0
        return BOUNDARY.split(text).mapNotNull { part ->
            val at = text.indexOf(part, offset).also { offset = it + part.length }
            val line = starts.last { it.first <= at }.second
            part.trim().takeIf { it.isNotEmpty() }?.let { Sentence(it, line, segment) }
        }
    }

    private val ITEM = Regex("""^(?:[-*+]|\d+[.)])\s+""")
    private val BOUNDARY = Regex("""(?<!\b(?:e\.g|i\.e|etc|vs|cf)\.)(?<=[.!?])["')\]]*\s+(?=\S)""")
}
