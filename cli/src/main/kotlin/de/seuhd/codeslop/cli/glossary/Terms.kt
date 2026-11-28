package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind

/**
 * The text of a repository that its glossary covers, read through the language adapters and their lexers. It holds
 * the comments, the Markdown files, and the string literals with prose of the source files outside the tests. It also
 * holds the identifiers, each split into its words.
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

    /** Reads the file at [path] with [text]. */
    fun add(
        path: String,
        text: String
    ) {
        if (path.lowercase().endsWith(".md")) {
            Sources.markdown(path, MarkdownLines.split(text)).forEach(::add)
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
        val exemptions =
            ExemptionComment.from(
                config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        Sources.comments(path, CommentExtractor(syntax, exemptions).groups(file)).forEach(::add)
        val test = language.testPatterns.any { it.containsMatchIn(path) }
        if (!test) {
            file.tokens.indices
                .filter { file.tokens[it].kind == Token.Kind.STRING && prose(file.tokens[it].text) }
                .forEach { lines += Line(path, file.tokens.line(it), file.tokens[it].text, TextKind.MESSAGE) }
        }
        file.tokens.indices.filter { file.tokens[it].kind == Token.Kind.WORD }.forEach { index ->
            val name = file.tokens[index].text
            val words = split(name)
            if (words.isNotEmpty()) identifiers += Identifier(path, file.tokens.line(index), name, words)
        }
    }

    private fun add(passage: Passage) {
        passage.lines.forEachIndexed { index, line ->
            lines +=
                Line(passage.path, passage.line + index, line, passage.kind)
        }
    }

    companion object {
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
