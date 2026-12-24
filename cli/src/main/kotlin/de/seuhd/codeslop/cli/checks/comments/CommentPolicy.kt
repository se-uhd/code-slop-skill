package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import java.util.regex.PatternSyntaxException

/**
 * The settings of the comment rules from the table `[comments]` of `code-slop.toml`.
 *
 * @property languages the languages of the check in the configuration, or null when the configuration lists none
 * @property rules the rules that the check applies, all of [RULES] by default
 * @property adrDirectory the folder of the ADRs, or null to take the first of [ADR_DIRECTORIES] that exists
 * @property references the forms that `comment-is-a-reference` takes: `adr`, `adr-draft`, `doc`, and `external`
 * @property adrRepositories the other repositories whose records an `adr` reference may name, as in `<name> ADR-1`
 * @property externalPrefix the text that opens the reference to an external constraint, before its link
 * @property oneReferenceLine whether a reference has one line, unless external or opened by a suppression comment
 * @property maxDocLines the maximum lines of a doc comment, or null for no limit, as `short-doc-comment` has no default
 * @property maxPackageLines the maximum lines of a package comment, [maxDocLines] unless the table sets it
 * @property maxLineLength the maximum characters of a line with a comment, or null for no limit (`short-comment-lines`)
 * @property directiveExemptsGroup whether a directive exempts its whole group instead of only its own lines
 * @property countBlankDocLines whether a blank line of a doc comment counts toward [maxDocLines]
 * @property directives the patterns of directives that a repository adds to those of each comment profile
 */
data class CommentPolicy(
    val languages: List<String>?,
    val exclude: List<String>,
    val adrDirectory: String?,
    val references: Set<String>,
    val oneReferenceLine: Boolean,
    val maxReferenceLines: Int,
    val maxDocLines: Int?,
    val maxPackageLines: Int?,
    val directiveExemptsGroup: Boolean,
    val countBlankDocLines: Boolean,
    val rules: Set<String> = RULES,
    private val directives: List<String> = emptyList(),
    val externalPrefix: String = EXTERNAL_PREFIX,
    val maxLineLength: Int? = null,
    val adrRepositories: List<String> = emptyList()
) {
    /**
     * The problems of the table: a rule that `check-comments` does not have, or `short-doc-comment` or
     * `short-comment-lines` in [rules] without a limit. A directive that is not a valid pattern and a name of
     * [adrRepositories] that is not one word are problems too. [named] is true when the table lists its rules.
     */
    fun problems(named: Boolean = false): List<String> =
        listOf(
            listOfNotNull(
                "[comments] rules names the unknown rules ${rules - RULES}.".takeIf { (rules - RULES).isNotEmpty() },
                "[comments] rules names short-doc-comment, which needs max-doc-lines or max-package-lines.".takeIf {
                    named && "short-doc-comment" in rules && maxDocLines == null && maxPackageLines == null
                },
                "[comments] rules names short-comment-lines, which needs max-line-length.".takeIf {
                    named && "short-comment-lines" in rules && maxLineLength == null
                }
            ),
            directives.mapNotNull(::invalid),
            adrRepositories.filterNot(REPOSITORY_NAME::matches).map {
                "[comments] adr-repositories holds \"$it\", which is not a name of letters, digits, '.', '_', and '-'."
            }
        ).flatten()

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
                references = (config.strings("references") ?: listOf("adr", "external")).toSet(),
                oneReferenceLine = config.string("reference-lines") == "one",
                maxReferenceLines = maximum(config, "max-reference-lines") ?: DEFAULT_REFERENCE_LINES,
                maxDocLines = maxDocLines,
                maxPackageLines = maximum(config, "max-package-lines") ?: maxDocLines,
                directiveExemptsGroup = config.bool("directive-exempts-group") ?: false,
                countBlankDocLines = config.bool("count-blank-doc-lines") ?: false,
                rules = config.strings("rules")?.toSet() ?: RULES,
                directives = config.strings("directives").orEmpty(),
                externalPrefix = config.string("external-prefix") ?: EXTERNAL_PREFIX,
                maxLineLength = maximum(config, "max-line-length"),
                adrRepositories = config.strings("adr-repositories").orEmpty()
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
                "comment-is-a-reference",
                "short-reference",
                "short-doc-comment",
                "contract-has-doc-comment",
                "short-comment-lines"
            )

        /** The usual folders of ADRs, in the order in which the check looks for them. */
        val ADR_DIRECTORIES = listOf("docs/adr", "doc/adr", "docs/decisions", "doc/decisions")

        private const val EXTERNAL_PREFIX = "External: "

        private val REPOSITORY_NAME = Regex("""[\w.-]+""")

        // ADR-005 an external reference and a reference with a suppression comment have up to three lines
        private const val DEFAULT_REFERENCE_LINES = 3
    }
}
