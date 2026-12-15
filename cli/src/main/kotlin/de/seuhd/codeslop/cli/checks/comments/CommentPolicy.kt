package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import java.util.regex.PatternSyntaxException

/**
 * The settings of the comment rules from the table `[comments]` of `code-slop.toml`.
 *
 * @property languages the languages of the check in the configuration, or null when the configuration lists none
 * @property rules the rules that the check applies, all of [RULES] by default
 * @property adrDirectory the folder of the decision records, or null to take the first of [ADR_DIRECTORIES] that exists
 * @property pointers the kinds of pointer that `comment-is-a-pointer` takes: `adr`, `adr-draft`, `doc`, and `external`
 * @property externalPrefix the text that opens the pointer to an external constraint, before its link
 * @property onePointerLine whether a pointer has one line, unless it is external or starts with an exemption comment
 * @property maxDocLines the maximum lines of a doc comment, or null for no limit, as `short-doc-comment` has no default
 * @property maxPackageLines the maximum lines of a package comment, [maxDocLines] unless the table sets it
 * @property maxLineLength the maximum characters of a line with a comment, or null for no limit (`short-comment-lines`)
 * @property directiveExemptsGroup whether a directive exempts its whole group instead of only its own lines
 * @property countBlankDocLines whether a blank line of a doc comment counts toward [maxDocLines]
 * @property draftFlag whether `check-comments --drafts` accepts a pointer to a draft decision record (`adr-draft`)
 * @property directives the patterns of directives that a repository adds to those of each comment profile
 */
data class CommentPolicy(
    val languages: List<String>?,
    val exclude: List<String>,
    val adrDirectory: String?,
    val pointers: Set<String>,
    val onePointerLine: Boolean,
    val maxPointerLines: Int,
    val maxDocLines: Int?,
    val maxPackageLines: Int?,
    val directiveExemptsGroup: Boolean,
    val countBlankDocLines: Boolean,
    val draftFlag: Boolean = false,
    val rules: Set<String> = RULES,
    private val directives: List<String> = emptyList(),
    val externalPrefix: String = EXTERNAL_PREFIX,
    val maxLineLength: Int? = null
) {
    /** This policy for a run with `--drafts` when [drafts] is true, which accepts drafts if [draftFlag] allows it. */
    fun withDrafts(drafts: Boolean): CommentPolicy =
        if (drafts && draftFlag) copy(pointers = pointers + "adr-draft") else this

    /**
     * The problems of the table: a rule that `check-comments` does not have, `short-doc-comment` or
     * `short-comment-lines` in [rules] without a limit, or a directive that is not a valid pattern. [named] is true
     * when the table lists its rules.
     */
    fun problems(named: Boolean = false): List<String> =
        listOfNotNull(
            "[comments] rules names the unknown rules ${rules - RULES}.".takeIf { (rules - RULES).isNotEmpty() },
            "[comments] rules names short-doc-comment, which needs max-doc-lines or max-package-lines.".takeIf {
                named && "short-doc-comment" in rules && maxDocLines == null && maxPackageLines == null
            },
            "[comments] rules names short-comment-lines, which needs max-line-length.".takeIf {
                named && "short-comment-lines" in rules && maxLineLength == null
            }
        ) + directives.mapNotNull(::invalid)

    /** The patterns of [directives]. Throws [ConfigException] for a pattern that is not a valid regular expression. */
    fun directivePatterns(): List<Regex> =
        directives.map { pattern -> invalid(pattern)?.let { throw ConfigException(it) } ?: Regex(pattern) }

    private fun invalid(pattern: String): String? =
        try {
            Regex(pattern)
            null
        } catch (e: PatternSyntaxException) {
            "[comments] directives holds \"$pattern\", which is not a valid regular expression: ${e.description}."
        }

    companion object {
        /** Reads the policy from the table [config]. Throws [ConfigException] for a wrong type or a maximum below 1. */
        fun from(config: Config): CommentPolicy {
            val maxDocLines = maximum(config, "max-doc-lines")
            return CommentPolicy(
                languages = config.strings("languages"),
                exclude = config.strings("exclude").orEmpty(),
                adrDirectory = config.string("adr-directory")?.trimEnd('/'),
                pointers = (config.strings("pointers") ?: listOf("adr", "external")).toSet(),
                onePointerLine = config.string("pointer-lines") == "one",
                maxPointerLines = maximum(config, "max-pointer-lines") ?: DEFAULT_POINTER_LINES,
                maxDocLines = maxDocLines,
                maxPackageLines = maximum(config, "max-package-lines") ?: maxDocLines,
                directiveExemptsGroup = config.bool("directive-exempts-group") ?: false,
                countBlankDocLines = config.bool("count-blank-doc-lines") ?: false,
                draftFlag = config.bool("draft-flag") ?: false,
                rules = config.strings("rules")?.toSet() ?: RULES,
                directives = config.strings("directives").orEmpty(),
                externalPrefix = config.string("external-prefix") ?: EXTERNAL_PREFIX,
                maxLineLength = maximum(config, "max-line-length")
            )
        }

        private fun maximum(
            config: Config,
            key: String
        ): Int? =
            config.int(key)?.also {
                if (it < 1) throw ConfigException("[comments] $key is $it, but a maximum must be at least 1.")
            }

        /** The rules of `check-comments`. */
        val RULES =
            setOf(
                "comment-is-a-pointer",
                "short-pointer",
                "short-doc-comment",
                "contract-has-doc-comment",
                "no-avoided-words-in-comments",
                "short-comment-lines"
            )

        /** The usual folders of decision records, in the order in which the check looks for them. */
        val ADR_DIRECTORIES = listOf("docs/adr", "doc/adr", "docs/decisions", "doc/decisions")

        private const val EXTERNAL_PREFIX = "External: "

        private const val DEFAULT_POINTER_LINES = 3
    }
}
