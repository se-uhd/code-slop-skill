package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The comment conventions of a language from `profiles/<language>/comments/profile.toml`: the markers of a doc comment,
 * the patterns of a declaration that a lead comment documents, and the directives of tools. The pattern of the start
 * of a function matches in the code of the whole file, with `^` at the start of each line.
 *
 * @property docLead the first line of a declaration, so that the comment group right above it is its doc comment
 * @property docHeader whether the comment group at the start of a file, after a shebang and [prolog], is a doc comment
 * @property functionLead the start of a function, such as `\bfunc\b`, so that no comment in its body is a doc comment
 * @property typeBraces the keywords of a type with braces, such as `struct`, that a signature can hold before the body
 * @property trailingDoc whether a comment after code documents the code, unless the code matches [trailingDocExcept]
 * @property bodyDelimiters the characters that open and close a function body instead of braces, such as `:` and `;`
 * @property bodyBrackets the brackets that open a function body, `{` by default, such as `(` of a subshell
 * @property contractLead the start of a declaration that is a contract in a library, such as a function ([Contracts])
 * @property prolog the lines before the doc comment at the start of a file, such as the declaration of an XML document
 * @property docBlocks whether a block comment is a doc comment where a line comment is one, as in XML
 */
data class CommentSyntax(
    val docMarkers: List<String>,
    val docLead: Regex?,
    val packageLead: Regex?,
    val docHeader: Boolean,
    val functionLead: Regex?,
    val typeBraces: Set<String>,
    val trailingDoc: Boolean,
    val trailingDocExcept: Regex?,
    val directives: List<Regex>,
    val bodyDelimiters: Pair<Char, Char>? = null,
    val contractLead: Regex? = null,
    val bodyBrackets: Set<Char> = setOf('{'),
    val prolog: Regex? = null,
    val docBlocks: Boolean = false
) {
    /** The lines of the function bodies of [file], or none without [functionLead]. */
    fun bodies(file: SourceFile): List<IntRange> =
        functionLead?.let { FunctionBodies(it, typeBraces, bodyDelimiters, bodyBrackets).lines(file) }.orEmpty()

    companion object {
        val NONE = CommentSyntax(emptyList(), null, null, false, null, emptySet(), false, null, emptyList())

        /** The conventions of the comment profile of [language], with [directives] after those of the profile. */
        fun of(
            language: String,
            directives: List<Regex>
        ): CommentSyntax {
            val syntax =
                Profile.bundled
                    .firstOrNull { it.id == "$language/comments" }
                    ?.config
                    ?.let(::from) ?: NONE
            return syntax.copy(directives = syntax.directives + directives)
        }

        fun from(profile: Config): CommentSyntax =
            CommentSyntax(
                docMarkers = profile.strings("doc-markers").orEmpty(),
                docLead = profile.string("doc-lead")?.let(::Regex),
                packageLead = profile.string("package-lead")?.let(::Regex),
                docHeader = profile.bool("doc-header") ?: false,
                functionLead = profile.string("function-lead")?.let { Regex(it, RegexOption.MULTILINE) },
                typeBraces = profile.strings("type-braces").orEmpty().toSet(),
                trailingDoc = profile.bool("trailing-doc") ?: false,
                trailingDocExcept = profile.string("trailing-doc-except")?.let(::Regex),
                directives = profile.strings("directives").orEmpty().map(::Regex),
                bodyDelimiters =
                    profile.strings("body-delimiters")?.let { (open, close) -> open.single() to close.single() },
                contractLead = profile.string("contract-lead")?.let { Regex(it, RegexOption.MULTILINE) },
                bodyBrackets = profile.strings("body-brackets")?.mapTo(HashSet()) { it.single() } ?: setOf('{'),
                prolog = profile.string("prolog")?.let(::Regex),
                docBlocks = profile.bool("doc-blocks") ?: false
            )
    }
}
