package de.seuhd.codeslop.cli.writing

/**
 * A kind of text, as the field `kinds` of a rule of `rules/writing.toml` holds it. The files and the commits of a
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

    /** A text that tells an agent or a person what to do, such as a skill, `AGENTS.md`, or a rule of a catalog. */
    INSTRUCTION("instruction"),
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
 * [indent] counts the spaces before the mark of a list item of a Markdown file, so that a nested item has more.
 * [alert] tells whether the passage is the text of a GitHub alert, such as `> [!NOTE]`.
 */
data class Passage(
    val kind: TextKind,
    val path: String,
    val line: Int,
    val lines: List<String>,
    val role: Role = Role.TEXT,
    val indent: Int = 0,
    val alert: Boolean = false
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

    /** Whether the passage is in English, or too short to tell, as [English] reads it. */
    val english: Boolean by lazy { English.reads(prose) != false }

    /**
     * The lines in another language than English, such as the original above its translation. A line too short to tell
     * takes the language of the passage.
     */
    val otherLines: Set<Int> by lazy {
        prose
            .withIndex()
            .filter { !(English.reads(listOf(it.value)) ?: english) }
            .map { line + it.index }
            .toSet()
    }

    /** The sentences of the passage with their lines. A `\\n` of a message breaks its line. */
    val sentences: List<Sentence> by lazy {
        if (role == Role.TABLE || role == Role.QUOTE) {
            emptyList()
        } else {
            Prose.sentences(prose, line, escapes = kind == TextKind.MESSAGE)
        }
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
    val candidate: Boolean = false,
    /** The line of the label of the list of the finding, whose exemption comment exempts the finding too. */
    val label: Int? = null,
    /** Whether the passage names a reason why a step waits, which the hooks skip in an answer to their question. */
    val reason: Boolean = false
) {
    override fun toString(): String = "$path:$line: $message"
}

/** How the detectors read prose: the cleaned lines and the sentences. */
object Prose {
    /** The word that stands for a code span, a link target, a URL, a quotation, or a placeholder of a value. */
    const val PLACEHOLDER = "X"

    private val CODE = Regex("`+[^`]*`+")
    private val HTML_CODE = Regex("""<(code|kbd|samp|var)\b[^>]*>.*?</\1>""")
    private val LINK = Regex("""\[([^]]*)]\([^)]*\)""")
    private val REFERENCE = Regex("""\{@\w+ [^}]*}|\[[\w.#]+]""")
    private val URL = Regex("""\bhttps?://\S+?(?=[.,;:!?)\]'"]*(?:\s|$))""")
    private val INVISIBLE = Regex("[\u200B-\u200D\u2060\uFEFF]")
    private val VALUE = Regex("""\$\{[^}]*}|\$\w+|%[-+ 0#]*\d*(?:\.\d+)?[a-zA-Z]|\{\d*}""")

    /**
     * [line] with each code span, HTML element of code such as `<kbd>`, URL, quotation, and reference of a doc comment
     * replaced by one word, and the text of a link without its target. A quotation keeps the mark that ends it, and a
     * URL keeps none of the marks after it. With [values], a placeholder of a value in a message is one word too.
     */
    fun clean(
        line: String,
        values: Boolean = false
    ): String {
        val text =
            line
                .replace(INVISIBLE, "")
                .replace(HTML_CODE, PLACEHOLDER)
                .replace(CODE, PLACEHOLDER)
                .replace(LINK, "$1")
                .replace(URL, PLACEHOLDER)
                .replace(REFERENCE, PLACEHOLDER)
                .let { Quotations.replace(it, PLACEHOLDER) }
        return if (values) text.replace(VALUE, PLACEHOLDER) else text
    }

    /**
     * [lines] cleaned as [clean] cleans one line. A code span or a quotation that a line opens and a later line of its
     * paragraph closes is one word on the line that opens it, and [Quotations] tells the quotes apart. Each cleaned
     * line stays at the line of its text.
     */
    fun clean(
        lines: List<String>,
        values: Boolean
    ): List<String> {
        val code =
            carry(lines, Mark(::openCode, { text, _ -> text.indexOf('`') }, quotes = false)).map {
                it.replace(CODE, PLACEHOLDER)
            }
        return carry(code, Mark(Quotations::unclosed, Quotations::close, quotes = true)).map { clean(it, values) }
    }

    private fun openCode(text: String): Int = if (text.count { it == '`' } % 2 == 1) text.lastIndexOf('`') else -1

    private class Mark(
        val open: (String) -> Int,
        val close: (String, Char) -> Int,
        val quotes: Boolean
    ) {
        fun kept(quote: Char): String = if (quotes && Quotations.typographic(quote)) quote.toString() else ""
    }

    private fun carry(
        lines: List<String>,
        mark: Mark
    ): List<String> {
        var opener: Char? = null
        return lines.mapIndexed { index, line ->
            var text = line
            opener?.let { quote ->
                val close = mark.close(text, quote)
                val end = if (mark.quotes && close >= 0) Quotations.end(text, close) else ""
                text = if (close < 0) "" else end + mark.kept(text[close]) + text.substring(close + 1)
                opener = quote.takeIf { close < 0 && line.isNotBlank() }
            }
            val start = if (opener == null) mark.open(text) else -1
            val quote = text.getOrNull(start)
            val paragraph = lines.drop(index + 1).takeWhile { it.isNotBlank() }
            if (quote != null && paragraph.any { mark.close(it, quote) >= 0 }) {
                text = text.substring(0, start) + mark.kept(quote) + PLACEHOLDER
                opener = quote
            }
            text
        }
    }

    /**
     * The sentences of [lines] from line [first]. A blank line, an item, a tag, a row of a table with a gap of two
     * spaces, and a line after a row or a colon start a paragraph. A sentence ends at `.`, `!`, or `?` before a
     * space, except after an abbreviation such as `e.g.`. With [escapes], a `\\n` breaks a line as a line break does.
     */
    fun sentences(
        lines: List<String>,
        first: Int,
        escapes: Boolean = false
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
        val numbered =
            lines.flatMapIndexed { index, line ->
                (if (escapes) line.split(NEWLINE) else listOf(line)).map { first + index to it.trim() }
            }
        numbered.forEachIndexed { index, (number, line) ->
            val previous = numbered.getOrNull(index - 1)?.second.orEmpty()
            val breaks =
                line.isEmpty() || ITEM.containsMatchIn(line) || line.startsWith("@") || ROW.containsMatchIn(line) ||
                    ROW.containsMatchIn(previous) || previous.endsWith(":")
            if (breaks) flush()
            if (line.isNotEmpty()) {
                if (text.isNotEmpty()) text.append(' ')
                starts += text.length to number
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
    private val ROW = Regex("""[^\s.!?:;](?: {2,}|\t)\S""")
    private const val NEWLINE = "\\n"
    private val BOUNDARY =
        Regex(
            """(?<!\b(?:e\.g|i\.e|etc|vs|cf)\.)(?<=[.!?])["'\u201d\u2019\u00bb)\]]*\s+(?=\S)|""" +
                """(?<=\betc\.["'\u201d\u2019\u00bb)\]]{0,3})\s+(?=\p{Lu})"""
        )
}
