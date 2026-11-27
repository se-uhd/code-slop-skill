package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config

/**
 * The settings of the comment rules from the table `[comments]` of `code-slop.toml`.
 *
 * @property pointers the kinds of pointer that CM1 accepts: `adr`, `adr-draft`, `doc`, and `external`
 * @property onePointerLine whether a pointer other than an external constraint has one line (`pointer-lines = "one"`),
 *   or whether CM2 limits every pointer to [maxPointerLines]
 * @property directiveExemptsGroup whether a directive exempts the further lines of its group, or whether the rules
 *   leave out only the lines of the directives
 * @property countBlankDocLines whether a blank line of a doc comment counts toward [maxDocLines]
 */
data class CommentPolicy(
    val languages: List<String>,
    val exclude: List<String>,
    val adrDirectory: String,
    val pointers: Set<String>,
    val onePointerLine: Boolean,
    val maxPointerLines: Int,
    val maxDocLines: Int,
    val maxPackageLines: Int,
    val directiveExemptsGroup: Boolean,
    val countBlankDocLines: Boolean
) {
    companion object {
        /** The languages that the detekt rules of code-slop do not cover, which `check-comments` covers by default. */
        val DEFAULT_LANGUAGES = listOf("go", "typescript", "swift", "shell", "lua", "python", "applescript")

        fun from(config: Config): CommentPolicy {
            val maxDocLines = config.int("max-doc-lines") ?: DEFAULT_DOC_LINES
            return CommentPolicy(
                languages = config.strings("languages") ?: DEFAULT_LANGUAGES,
                exclude = config.strings("exclude").orEmpty(),
                adrDirectory = (config.string("adr-directory") ?: "doc/adr").trimEnd('/'),
                pointers = (config.strings("pointers") ?: listOf("adr", "external")).toSet(),
                onePointerLine = config.string("pointer-lines") == "one",
                maxPointerLines = config.int("max-pointer-lines") ?: DEFAULT_POINTER_LINES,
                maxDocLines = maxDocLines,
                maxPackageLines = config.int("max-package-lines") ?: maxDocLines,
                directiveExemptsGroup = config.bool("directive-exempts-group") ?: false,
                countBlankDocLines = config.bool("count-blank-doc-lines") ?: false
            )
        }

        private const val DEFAULT_DOC_LINES = 5
        private const val DEFAULT_POINTER_LINES = 3
    }
}
