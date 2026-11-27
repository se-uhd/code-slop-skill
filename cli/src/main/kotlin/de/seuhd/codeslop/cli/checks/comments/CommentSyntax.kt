package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config

/**
 * The comment conventions of a language from `profiles/<language>/comments/profile.toml`: the markers of a doc comment,
 * the patterns of a declaration that a lead comment documents, and the directives of tools.
 *
 * @property docLead the first line of a declaration, so that the comment group right above it is its doc comment
 * @property docHeader whether the comment group at the start of a file, after a shebang, is a doc comment
 * @property bodies the start of a function body up to its brace, inside which no comment is a doc comment
 * @property trailingDoc whether a comment after code outside a function body documents that code, unless the code
 *   matches [trailingDocExcept]
 */
data class CommentSyntax(
    val docMarkers: List<String>,
    val docLead: Regex?,
    val packageLead: Regex?,
    val docHeader: Boolean,
    val bodies: Regex?,
    val trailingDoc: Boolean,
    val trailingDocExcept: Regex?,
    val directives: List<Regex>
) {
    companion object {
        val NONE = CommentSyntax(emptyList(), null, null, false, null, false, null, emptyList())

        fun from(profile: Config): CommentSyntax =
            CommentSyntax(
                docMarkers = profile.strings("doc-markers").orEmpty(),
                docLead = profile.string("doc-lead")?.let(::Regex),
                packageLead = profile.string("package-lead")?.let(::Regex),
                docHeader = profile.bool("doc-header") ?: false,
                bodies = profile.string("bodies")?.let(::Regex),
                trailingDoc = profile.bool("trailing-doc") ?: false,
                trailingDocExcept = profile.string("trailing-doc-except")?.let(::Regex),
                directives = profile.strings("directives").orEmpty().map(::Regex)
            )
    }
}
