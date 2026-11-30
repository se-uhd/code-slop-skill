package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentExemptions
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.markdown.MarkdownExemptions
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind

/**
 * The text of a repository that its glossary covers, read through the language adapters and their lexers. It holds the
 * prose of the comments, the Markdown files, and the string literals with prose of the source files outside the tests.
 * Quotations and the lines that an exemption comment of `no-avoided-words-in-markdown` or
 * `no-avoided-words-in-comments` covers stay out. It also holds the identifiers, each split into its words.
 */
class Terms(
    private val config: Config
) {
    /** A line of prose of a file, as the checks of the glossary read it. */
    data class Line(
        val path: String,
        val line: Int,
        val text: String,
        val kind: TextKind
    )

    /** An identifier of a file, with its words in lowercase. */
    data class Identifier(
        val path: String,
        val line: Int,
        val name: String,
        val words: List<String>
    )

    val lines = mutableListOf<Line>()
    val identifiers = mutableListOf<Identifier>()

    private val exemptions =
        ExemptionComment.from(
            config,
            Catalog.bundled.rules
                .map { it.id }
                .toSet()
        )

    /** Reads the file at [path] with [text]. */
    fun add(
        path: String,
        text: String
    ) {
        if (path.lowercase().endsWith(".md")) {
            val lines = MarkdownLines.split(text)
            val exempt = MarkdownExemptions(lines, exemptions)
            Sources.markdown(path, lines).forEach { add(it) { line -> exempt.covers(AVOIDED_IN_MARKDOWN, line - 1) } }
            return
        }
        val language = Languages.of(path) ?: return
        val file = SourceFile(path, language, text)
        val syntax =
            Profile.bundled
                .firstOrNull { it.id == "${language.id}/comments" }
                ?.config
                ?.let(CommentSyntax::from)
                ?: CommentSyntax.NONE
        val groups = CommentExtractor(syntax, exemptions).groups(file)
        val exempt = CommentExemptions(file, groups, exemptions)
        Sources.comments(path, groups).forEach { add(it) { line -> exempt.covers(AVOIDED_IN_COMMENTS, line) } }
        val test = language.testPatterns.any { it.containsMatchIn(path) }
        if (!test) {
            val tokens = file.tokens
            tokens
                .literals
                .among(tokens.indices)
                .filter { prose(tokens.literals.text(it)) }
                .forEach { lines += Line(path, tokens.line(it.first), tokens.literals.text(it), TextKind.MESSAGE) }
        }
        file.tokens.indices.filter { file.tokens[it].kind == Token.Kind.WORD }.forEach { index ->
            val name = file.tokens[index].text
            val words = split(name)
            if (words.isNotEmpty()) identifiers += Identifier(path, file.tokens.line(index), name, words)
        }
    }

    private fun add(
        passage: Passage,
        exempt: (Int) -> Boolean
    ) {
        if (passage.role == Passage.Role.QUOTE) return
        passage.prose.forEachIndexed { index, line ->
            if (!exempt(passage.line + index)) lines += Line(passage.path, passage.line + index, line, passage.kind)
        }
    }

    companion object {
        private const val AVOIDED_IN_MARKDOWN = "no-avoided-words-in-markdown"
        private const val AVOIDED_IN_COMMENTS = "no-avoided-words-in-comments"
        private val WORDS = Regex("""[A-Z]+(?![a-z])|[A-Z]?[a-z]+|\d+""")

        /** The words of an identifier in lowercase, as in `ExemptionComment` or `exemption_comment`. */
        fun split(name: String): List<String> =
            WORDS
                .findAll(name)
                .map { it.value.lowercase() }
                .filter { word -> word.length > 1 && word.none(Char::isDigit) }
                .toList()

        /** Whether a string literal reads as prose: three or more words of letters. */
        fun prose(text: String): Boolean =
            text.split(Regex("""\s+""")).count { word -> word.length > 1 && word.all(Char::isLetter) } >= MIN_WORDS

        private const val MIN_WORDS = 3
    }
}
