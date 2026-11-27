package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config

/**
 * The settings of the comment rules from the table `[comments]` of `code-slop.toml`.
 *
 * @property languages the languages to check, which a repository names, or null when it names none
 * @property rules the rules that the check applies, all of [RULES] by default
 * @property pointers the kinds of pointer that CM1 accepts: `adr`, `adr-draft`, `doc`, and `external`
 * @property onePointerLine whether a pointer other than an external constraint has one line (`pointer-lines = "one"`),
 *   or whether CM2 limits every pointer to [maxPointerLines]
 * @property directiveExemptsGroup whether a directive exempts the further lines of its group, or whether the rules
 *   leave out only the lines of the directives
 * @property countBlankDocLines whether a blank line of a doc comment counts toward [maxDocLines]
 * @property draftFlag whether `check-comments --drafts` accepts a pointer to a draft decision record (`adr-draft`)
 */
data class CommentPolicy(
    val languages: List<String>?,
    val exclude: List<String>,
    val adrDirectory: String,
    val pointers: Set<String>,
    val onePointerLine: Boolean,
    val maxPointerLines: Int,
    val maxDocLines: Int,
    val maxPackageLines: Int,
    val directiveExemptsGroup: Boolean,
    val countBlankDocLines: Boolean,
    val draftFlag: Boolean = false,
    val rules: Set<String> = RULES
) {
    /** The policy of a run with `--drafts` when [drafts] is set, which accepts drafts when [draftFlag] allows it. */
    fun withDrafts(drafts: Boolean): CommentPolicy =
        if (drafts && draftFlag) copy(pointers = pointers + "adr-draft") else this

    companion object {
        fun from(config: Config): CommentPolicy {
            val maxDocLines = config.int("max-doc-lines") ?: DEFAULT_DOC_LINES
            return CommentPolicy(
                languages = config.strings("languages"),
                exclude = config.strings("exclude").orEmpty(),
                adrDirectory = (config.string("adr-directory") ?: "doc/adr").trimEnd('/'),
                pointers = (config.strings("pointers") ?: listOf("adr", "external")).toSet(),
                onePointerLine = config.string("pointer-lines") == "one",
                maxPointerLines = config.int("max-pointer-lines") ?: DEFAULT_POINTER_LINES,
                maxDocLines = maxDocLines,
                maxPackageLines = config.int("max-package-lines") ?: maxDocLines,
                directiveExemptsGroup = config.bool("directive-exempts-group") ?: false,
                countBlankDocLines = config.bool("count-blank-doc-lines") ?: false,
                draftFlag = config.bool("draft-flag") ?: false,
                rules = config.strings("rules")?.toSet() ?: RULES
            )
        }

        /** The rules of `check-comments`. */
        val RULES = setOf("CM1", "CM2", "CM3", "CM13")

        private const val DEFAULT_DOC_LINES = 5
        private const val DEFAULT_POINTER_LINES = 3
    }
}
