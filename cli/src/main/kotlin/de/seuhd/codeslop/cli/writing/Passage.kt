package de.seuhd.codeslop.cli.writing

/**
 * A kind of text, as listed in the field `kinds` of a rule in `rules/writing.toml`. Some kinds are in the files and
 * commits of a repository. The others are session texts: what an agent posts, such as a pull request, its briefs to
 * subagents, their reports, and its replies.
 */
enum class TextKind(
    val key: String
) {
    COMMENT("comment"),
    COMMIT("commit"),
    DOC("doc"),
    MESSAGE("message"),

    /** A text with directions for an agent or a person, such as a skill, `AGENTS.md`, or a rule of a catalog. */
    INSTRUCTION("instruction"),
    POST("post"),
    BRIEF("brief"),
    REPORT("report"),
    REPLY("reply");

    /** Whether the text is session Markdown outside the repository files. It also uses the examples of [DOC]. */
    val session: Boolean get() = this == POST || this == BRIEF || this == REPORT || this == REPLY

    companion object {
        fun of(key: String): TextKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * A piece of prose of one [kind], such as a comment group, a Markdown block, a bullet of a commit message, or a
 * message that a program prints. [line] is the number of its first line in the file or the commit message. [indent]
 * counts the spaces before the marker of a Markdown list item, so a nested item has more. [alert] is true for the text
 * of a GitHub alert, such as `> [!NOTE]`.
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
     * The part of a document that a passage is. A [Role.TITLE] is a first-level heading. A table row and a quotation
     * do not hold sentences by the writer.
     */
    enum class Role { TEXT, TITLE, HEADING, ITEM, TABLE, QUOTE }

    /** Whether the passage is a heading of any level, including the document title. */
    val heading: Boolean get() = role == Role.TITLE || role == Role.HEADING

    /**
     * The lines as [Prose.clean] cleans them, with each code span, URL, and quotation replaced by one word, and each
     * link replaced by its text.
     */
    val prose: List<String> by lazy { Prose.clean(lines, values = kind == TextKind.MESSAGE) }

    /** Whether [English] reads the passage as English or finds it too short for a decision. */
    val english: Boolean by lazy { English.reads(prose) != false }

    /**
     * The lines in a language other than English, such as an original above its translation. A line too short for a
     * decision takes the language of the passage.
     */
    val otherLines: Set<Int> by lazy {
        prose
            .withIndex()
            .filter { !(English.reads(listOf(it.value)) ?: english) }
            .map { line + it.index }
            .toSet()
    }

    /** The sentences of the passage with their line numbers. In a message, a `\\n` breaks the line. */
    val sentences: List<Sentence> by lazy {
        if (role == Role.TABLE || role == Role.QUOTE) {
            emptyList()
        } else {
            Prose.sentences(prose, line, escapes = kind == TextKind.MESSAGE)
        }
    }
}

/** A sentence of a passage and the line where it starts. [segment] is the index of its paragraph or item. */
data class Sentence(
    val text: String,
    val line: Int,
    val segment: Int
) {
    val words: List<String> get() = text.split(' ').filter { word -> word.any(Char::isLetterOrDigit) }
}

/** A finding of a writing rule that a [WritingDetector] reports at a line of a file or a commit message. */
data class WritingFinding(
    val rule: String,
    val path: String,
    val line: Int,
    val message: String,
    /** Whether a review judges the finding, as for a heuristic rule or a candidate kind of its rule. */
    val candidate: Boolean = false,
    /** The line of the label above the list that holds the finding. An exemption comment there exempts it too. */
    val label: Int? = null,
    /** Whether the passage names a reason why a step waits, which the hooks skip in an answer to their question. */
    val reason: Boolean = false
) {
    override fun toString(): String = "$path:$line: $message"
}

/** Cleans prose and splits it into sentences for the detectors. */
object Prose {
    /** The word that stands in for a code span, a link target, a URL, a quotation, or a value placeholder. */
    const val PLACEHOLDER = "X"

    private val CODE = Regex("`+[^`]*`+")
    private val HTML_CODE = Regex("""<(code|kbd|samp|var)\b[^>]*>.*?</\1>""")
    private val LINK = Regex("""\[([^]]*)]\([^)]*\)""")
    private val REFERENCE = Regex("""\{@\w+ [^}]*}|\[[\w.#]+]""")
    private val URL = Regex("""\bhttps?://\S+?(?=[.,;:!?)\]'"]*(?:\s|$))""")
    private val INVISIBLE = Regex("[\u200B-\u200D\u2060\uFEFF]")
    private val VALUE = Regex("""\$\{[^}]*}|\$\w+|%[-+ 0#]*\d*(?:\.\d+)?[a-zA-Z]|\{\d*}""")

    /**
     * [line] with each code span, HTML code element such as `<kbd>`, URL, quotation, and reference in a doc comment
     * replaced by one word, and each link replaced by its text. A quotation keeps its closing mark, and punctuation
     * after a URL stays. With [values], a value placeholder in a message becomes one word too.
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
     * [lines], each cleaned as [clean] cleans one line. A code span or a quotation that continues on later lines of its
     * paragraph becomes one word on the line where it opens, and [Quotations] distinguishes the quotes. The result has
     * one cleaned line for each line of [lines].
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
     * The sentences of [lines], numbered from line [first]. A paragraph starts at a blank line, an item, a tag, a row
     * with a gap of two spaces, and a line after such a row or a colon. A sentence ends at `.`, `!`, or `?` before a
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
