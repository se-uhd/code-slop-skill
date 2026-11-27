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
    /** One passage per comment group, without the lines of tool directives and exemption comments. */
    fun comments(
        path: String,
        groups: List<CommentGroup>
    ): List<Passage> =
        groups.mapNotNull { group ->
            val lines =
                group.lines.mapIndexed { index, line ->
                    if (group.directives[index] || group.exemptions[index]) "" else line
                }
            Passage(TextKind.COMMENT, path, group.textLine, lines).takeIf { lines.any { it.isNotBlank() } }
        }

    /**
     * The blocks of a Markdown file outside its front matter and code blocks: headings, paragraphs, list items with
     * their continuation lines, table rows, and quotations. The rows of a table of vocabulary to avoid quote words.
     */
    fun markdown(
        path: String,
        lines: List<String>
    ): List<Passage> {
        val blocks = Blocks(TextKind.DOC, path)
        var last = -2
        for ((index, line) in MarkdownLines(lines).text()) {
            if (index != last + 1) blocks.close()
            last = index
            markdownLine(blocks, index + 1, line)
        }
        return blocks.done()
    }

    private fun markdownLine(
        blocks: Blocks,
        number: Int,
        line: String
    ) {
        val trimmed = line.trim()
        if (!trimmed.startsWith("|")) blocks.endTable()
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
                blocks.single(number, trimmed.trimStart('>', ' '), Passage.Role.QUOTE)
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
     * trailers, the comment lines of a message file, and the diff below its scissors line stay out.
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

    /** The end of the body of a commit message before its trailers: the last paragraph when it holds only trailers. */
    private fun bodyEnd(body: List<String>): Int {
        val start = body.indexOfLast { it.isBlank() } + 1
        return if (body.drop(start).all { TRAILER.matches(it) }) start else body.size
    }

    /**
     * The messages of a source file: the string literals in the arguments and the trailing lambda of a call whose name
     * matches `calls` of `[messages]` of the comment profile of its language, or [extra]. The string literals after a
     * command of `commands`, such as `echo` in a shell script, are messages too.
     */
    fun messages(
        file: SourceFile,
        extra: List<Regex> = emptyList()
    ): List<Passage> {
        val table = profile(file.language.id)
        val calls = table.strings("calls").orEmpty().map(::Regex) + extra
        val commands = table.strings("commands").orEmpty().toSet()
        val tokens = file.tokens
        val strings = (callStrings(file, calls) + commandStrings(tokens, commands)).toSortedSet()
        return strings
            .map { index -> Passage(TextKind.MESSAGE, file.path, tokens.line(index), tokens[index].text.split('\n')) }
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
                    if (lambda ==
                        null
                    ) {
                        IntRange.EMPTY
                    } else {
                        lambda + 1 until maxOf(lambda + 1, tokens.partner(lambda))
                    }
                (call.arguments.flatten() + body).filter { tokens[it].kind == Token.Kind.STRING }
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
                    .takeWhile { tokens.line(it) == tokens.line(index) && tokens[it].text !in SEPARATORS }
                    .filter { tokens[it].kind == Token.Kind.STRING }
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

    /** The passages of one file or commit, built line by line, with a paragraph or an item open for more lines. */
    private class Blocks(
        private val kind: TextKind,
        private val path: String
    ) {
        private val passages = mutableListOf<Passage>()
        private var open: Passage? = null

        /** Whether the open table lists words to avoid, whose rows quote the words instead of using them. */
        private var vocabulary: Boolean? = null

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
            val quotes = vocabulary ?: AVOID_HEADER.containsMatchIn(text)
            vocabulary = quotes
            if (separator) close() else single(line, text, if (quotes) Passage.Role.QUOTE else Passage.Role.TABLE)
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
    private val AVOID_HEADER =
        Regex("""^\|\s*(?:Avoid|Do not use|Retired|Draft wording|Original wording)\b""", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
    private val ITEM = Regex("""^\s*(?:[-*+]|\d+[.)])\s+""")
    private val TABLE_SEPARATOR = Regex("""^\|?[\s:|-]+\|?$""")
    private val SKIPPED = Regex("""^(?:<!--|-->|<[a-zA-Z/]|\[[^]]+]:\s)""")
    private val TYPE = Regex("""^[a-z]+(?:\([^)]*\))?!?:\s*""")
    private val TRAILER = Regex("""^[A-Za-z][A-Za-z-]*: .+""")
    private const val SCISSORS = "# ------------------------ >8"
    private val SEPARATORS = setOf(";", "&&", "||", "|", "then", "do", "else", "(", "{")
}
