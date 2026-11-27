package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config

/**
 * The comment conventions of a language from `profiles/<language>/comments/profile.toml`: the markers of a doc comment,
 * the patterns of a declaration that a lead comment documents, and the directives of tools.
 *
 * @property docLead the first line of a declaration, so that the comment group right above it is its doc comment
 * @property docHeader whether the comment group at the start of a file, after a shebang, is a doc comment
 * @property functionKeyword the keyword of a function, such as `func`, whose body [FunctionBodies] finds by its
 *   brackets, so that no comment inside it is a doc comment
 * @property typeBraces the keywords of a type with braces, such as `struct`, that a signature can hold before the body
 * @property trailingDoc whether a comment after code outside a function body documents that code, unless the code
 *   matches [trailingDocExcept]
 */
data class CommentSyntax(
    val docMarkers: List<String>,
    val docLead: Regex?,
    val packageLead: Regex?,
    val docHeader: Boolean,
    val functionKeyword: String?,
    val typeBraces: Set<String>,
    val trailingDoc: Boolean,
    val trailingDocExcept: Regex?,
    val directives: List<Regex>
) {
    companion object {
        val NONE = CommentSyntax(emptyList(), null, null, false, null, emptySet(), false, null, emptyList())

        fun from(profile: Config): CommentSyntax =
            CommentSyntax(
                docMarkers = profile.strings("doc-markers").orEmpty(),
                docLead = profile.string("doc-lead")?.let(::Regex),
                packageLead = profile.string("package-lead")?.let(::Regex),
                docHeader = profile.bool("doc-header") ?: false,
                functionKeyword = profile.string("function-keyword"),
                typeBraces = profile.strings("type-braces").orEmpty().toSet(),
                trailingDoc = profile.bool("trailing-doc") ?: false,
                trailingDocExcept = profile.string("trailing-doc-except")?.let(::Regex),
                directives = profile.strings("directives").orEmpty().map(::Regex)
            )
    }
}
