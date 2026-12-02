package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.checks.comments.CommentGroup
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.lang.Tokens

/** The passages of the kinds of text: comment groups, Markdown files, commit messages, and messages of a program. */
object Sources {
    /**
     * One passage per comment group, without the lines of tool directives, exemption comments, and code. A license
     * notice is the text of its authors, so it gives no passage.
     */
    fun comments(
        path: String,
        groups: List<CommentGroup>
    ): List<Passage> =
        groups.filterNot { it.license }.mapNotNull { group ->
            val lines =
                group.lines.mapIndexed { index, line ->
                    if (group.directives[index] || group.exemptions[index] || group.code[index]) "" else line
                }
            Passage(TextKind.COMMENT, path, group.textLine, lines).takeIf { lines.any { it.isNotBlank() } }
        }

    /**
     * The blocks of a Markdown file outside its front matter, code blocks, and HTML comments. A block is a heading, a
     * paragraph, a list item with its lines, a table row, a quotation, or the text of a GitHub alert or an HTML line.
     * A table of [QuotedTables] quotes the words of its first column.
     */
    fun markdown(
        path: String,
        lines: List<String>
    ): List<Passage> {
        val text = MarkdownLines(lines).text(indented = true)
        val blocks = Blocks(TextKind.DOC, path, QuotedTables.headers(text))
        var last = -2
        var html: String? = null
        for ((index, line) in text) {
            if (index != last + 1) blocks.close()
            last = index
            val trimmed = line.trim()
            val end = html
            when {
                end != null -> blocks.close().also { if (end in line) html = null }
                trimmed.startsWith("<!--") && "-->" !in trimmed -> html = "-->"
                PRE.containsMatchIn(trimmed) && "</pre>" !in trimmed -> html = "</pre>"
                TAG_LINE.containsMatchIn(trimmed) -> markdownLine(blocks, index + 1, htmlText(trimmed))
                else -> markdownLine(blocks, index + 1, line)
            }
        }
        return blocks.done()
    }

    private fun htmlText(line: String): String =
        line.replace(HTML_CODE, "`${Prose.PLACEHOLDER}`").replace(TAG, " ").trim()

    private fun markdownLine(
        blocks: Blocks,
        number: Int,
        line: String
    ) {
        val trimmed = line.trim()
        if (!trimmed.startsWith("|")) blocks.endTable()
        if (!trimmed.startsWith(">")) blocks.endQuote()
        val heading = HEADING.find(line)
        val item = ITEM.find(line)
        when {
            trimmed.isEmpty() || SKIPPED.containsMatchIn(trimmed) || MarkdownLines.LINK_TARGET.matches(trimmed) -> {
                blocks.close()
            }

            heading != null -> {
                val role = if (line.startsWith("# ")) Passage.Role.TITLE else Passage.Role.HEADING
                blocks.single(number, heading.groupValues[1], role)
            }

            trimmed.startsWith("|") -> {
                blocks.row(number, trimmed, TABLE_SEPARATOR.matches(trimmed))
            }

            trimmed.startsWith(">") -> {
                blocks.quote(number, trimmed.trimStart('>', ' '))
            }

            item != null -> {
                blocks.open(number, line.substring(item.range.last + 1), Passage.Role.ITEM)
            }

            else -> {
                blocks.append(number, trimmed)
            }
        }
    }

    /**
     * The subject of a commit message without its type and scope, and each bullet or paragraph of its body. The
     * trailers, the comment lines of a message file, and the diff below its scissors line stay out. A trailer has a key
     * with a hyphen, such as `Co-Authored-By`, a key of an issue, such as `Fixes`, or a value that is a reference.
     */
    fun commit(
        label: String,
        message: String
    ): List<Passage> {
        val lines = message.lines().takeWhile { !it.startsWith(SCISSORS) }.map { if (it.startsWith("#")) "" else it }
        val blocks = Blocks(TextKind.COMMIT, label)
        val subject = lines.firstOrNull()?.replace(TYPE, "").orEmpty()
        if (subject.isNotBlank()) blocks.single(1, subject, Passage.Role.TEXT)
        val body = lines.drop(1).dropLastWhile { it.isBlank() }
        body.take(bodyEnd(body)).forEachIndexed { index, line ->
            val item = ITEM.find(line)
            when {
                line.isBlank() -> blocks.close()
                item != null -> blocks.open(index + 2, line.substring(item.range.last + 1), Passage.Role.ITEM)
                else -> blocks.append(index + 2, line.trim())
            }
        }
        return blocks.done()
    }

    private fun bodyEnd(body: List<String>): Int {
        var end = body.size
        while (end > 0 && TRAILER.matches(body[end - 1])) end--
        return end
    }

    /**
     * The string literals of a source file in a call or after a command of `[messages]` of the profile of its language
     * or of [repository], whose commands join a profile with commands. A call takes its arguments and trailing lambda,
     * and a command, such as `echo`, takes the strings up to its end or the bracket that closes its substitution.
     */
    fun messages(
        file: SourceFile,
        repository: MessageSettings = MessageSettings.NONE
    ): List<Passage> {
        val table = profile(file.language.id)
        val calls = table.strings("calls").orEmpty().map(::Regex) + repository.calls
        val commands =
            table
                .strings("commands")
                .orEmpty()
                .toSet()
                .let { if (it.isEmpty()) it else it + repository.commands }
        val tokens = file.tokens
        val literals = tokens.literals.among(callStrings(file, calls) + commandStrings(tokens, commands))
        return literals
            .map { Passage(TextKind.MESSAGE, file.path, tokens.line(it.first), tokens.literals.text(it).split('\n')) }
            .filter { passage -> passage.prose.any { line -> WORD.containsMatchIn(line) } }
    }

    private fun callStrings(
        file: SourceFile,
        calls: List<Regex>
    ): List<Int> {
        if (calls.isEmpty()) return emptyList()
        val tokens = file.tokens
        return file.calls
            .filter { call -> calls.any { it.matches(call.simpleName) || it.matches(call.name) } }
            .flatMap { call ->
                val lambda = call.link.lambda
                val body =
                    if (lambda == null) IntRange.EMPTY else lambda + 1 until maxOf(lambda + 1, tokens.partner(lambda))
                (call.arguments.flatten() + body.toList()).filter { tokens[it].kind == Token.Kind.STRING }
            }
    }

    private fun commandStrings(
        tokens: Tokens,
        commands: Set<String>
    ): List<Int> =
        tokens.indices
            .filter { index ->
                val token = tokens[index]
                token.kind == Token.Kind.WORD && token.text in commands && startsCommand(tokens, index)
            }.flatMap { index ->
                (index + 1 until tokens.size)
                    .takeWhile {
                        tokens.line(it) == tokens.line(index) && tokens[it].text !in SEPARATORS &&
                            tokens.partner(it) !in 0 until index
                    }.filter { tokens[it].kind == Token.Kind.STRING }
            }

    private fun startsCommand(
        tokens: Tokens,
        index: Int
    ): Boolean = index == 0 || tokens.line(index - 1) != tokens.line(index) || tokens[index - 1].text in SEPARATORS

    private fun profile(language: String): Config =
        Profile.bundled
            .firstOrNull { it.id == "$language/comments" }
            ?.config
            ?.table("messages") ?: Config.EMPTY

    private class Blocks(
        private val kind: TextKind,
        private val path: String,
        private val quoting: Set<Int> = emptySet()
    ) {
        private val passages = mutableListOf<Passage>()
        private var open: Passage? = null

        private var vocabulary: Boolean? = null
        private var alert = false

        fun close() {
            open?.let { passages += it }
            open = null
        }

        /** A row of a table: the header decides whether the table quotes words, and a separator holds no text. */
        fun row(
            line: Int,
            text: String,
            separator: Boolean
        ) {
            val quotes = vocabulary ?: (line in quoting)
            vocabulary = quotes
            val cells = if (quotes) FIRST_CELL.replace(text, "| ${Prose.PLACEHOLDER} |") else text
            if (separator) close() else single(line, cells, Passage.Role.TABLE)
        }

        /** A line of a quotation, or of a GitHub alert such as `> [!NOTE]`, whose text the writer wrote. */
        fun quote(
            line: Int,
            text: String
        ) {
            when {
                ALERT.matches(text) -> close().also { alert = true }
                !alert -> single(line, text, Passage.Role.QUOTE)
                text.isBlank() -> close()
                else -> append(line, text)
            }
        }

        /** Ends the open quotation, so that the next one is no alert. */
        fun endQuote() {
            alert = false
        }

        /** Ends the open table, so that the next row is a header. */
        fun endTable() {
            vocabulary = null
        }

        fun single(
            line: Int,
            text: String,
            role: Passage.Role
        ) {
            close()
            passages += Passage(kind, path, line, listOf(text), role)
        }

        fun open(
            line: Int,
            text: String,
            role: Passage.Role
        ) {
            close()
            open = Passage(kind, path, line, listOf(text), role)
        }

        fun append(
            line: Int,
            text: String
        ) {
            open = open?.let { it.copy(lines = it.lines + text) } ?: Passage(kind, path, line, listOf(text))
        }

        fun done(): List<Passage> {
            close()
            return passages
        }
    }

    private val WORD = Regex("""\p{L}{2,}""")

    /** The first header of a table of vocabulary to avoid. */
    val AVOID_HEADER =
        Regex("""^\|\s*(?:Avoid|Do not use|Retired|Draft wording|Original wording)\b""", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
    private val ITEM = Regex("""^\s*(?:[-*+]|\d+[.)])\s+""")

    /** The separator of the header of a table from its rows. */
    val TABLE_SEPARATOR = Regex("""^\|?[\s:|-]+\|?$""")
    private val SKIPPED = Regex("""^(?:<!--|-->|\[[^]]+]:\s)""")
    private val TAG_LINE = Regex("""^<[a-zA-Z/]""")
    private val TAG = Regex("""<[^>]*>""")
    private val HTML_CODE = Regex("""<(code|kbd|samp|var)\b[^>]*>.*?</\1>""")
    private val PRE = Regex("""<pre\b""")
    private val ALERT = Regex("""\[!(?:NOTE|TIP|IMPORTANT|WARNING|CAUTION)]""", RegexOption.IGNORE_CASE)

    /** The first cell of a row of a table. */
    val FIRST_CELL = Regex("""^\|[^|]*\|""")
    private val TYPE = Regex("""^[a-z]+(?:\([^)]*\))?!?:\s*""")
    private val TRAILER =
        Regex(
            """^(?:[A-Za-z]+(?:-[A-Za-z]+)+|Fixes|Closes|Resolves|Refs|Cc|Link): .+|""" +
                """^[A-Za-z]+: (?:\S+ )*?(?:<[^>\s]+>|#\d+|https?://\S+|[0-9a-f]{7,40})$"""
        )
    private const val SCISSORS = "# ------------------------ >8"
    private val SEPARATORS = setOf(";", "&&", "||", "|", "then", "do", "else", "(", "{")
}
