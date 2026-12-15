package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * The format of a commit message, read from the table `[commit]` of `code-slop.toml`. The defaults are those of
 * Conventional Commits 1.0.0: a subject `type(scope): description`, an optional body of free text after a blank line,
 * and the trailers as the last paragraph. With [body] [BodyStyle.BULLETS], the body holds only bullets, after an
 * optional summary. With [subjectStyle] [SubjectStyle.PLAIN], the subject is text without a type and a scope.
 *
 * @property maxSubject the maximum length of the subject in characters, or null for no limit
 * @property maxLine the maximum length of a body line in characters, or null for no limit
 * @property subjectPeriod whether the subject may end with a period
 * @property skipAuthors globs of the author emails whose commits a range skips, in which only `*` is special
 * @property checkMerges whether the check reads a message file while Git records a merge
 * @property advice the line that follows the violations, or null for none
 * @property example the lines of an example message, which follow [advice] with an indentation of two spaces
 * @property scopes the allowed scopes, or null for any scope that matches [scopePattern]
 * @property scopePattern the pattern of a scope when [scopes] is null
 * @property scopeDirectories patterns such as `internal/*` or `*/plugin.json` that add scopes, see [withScopesOf]
 * @property collapseBlankLines whether a message drops its leading blank lines and collapses each run of blank lines
 * @property utf16 whether a length counts UTF-16 code units instead of code points
 * @property trailer the pattern of a trailer line
 * @property trailersAfterSubject whether the last paragraph can be the trailers even when it is the whole body
 * @property body whether the body is free text or holds only bullets
 * @property bodyRequired whether a body must follow the subject
 * @property summary whether a body of bullets may open with a summary
 * @property subjectStyle whether the subject is `type(scope): description` or plain text
 */
data class CommitFormat(
    val types: List<String> = DEFAULT_TYPES,
    val maxSubject: Int? = null,
    val maxLine: Int? = null,
    val subjectPeriod: Boolean = true,
    val maxBullets: Int = 5,
    val maxBulletLines: Int = 2,
    val maxSummaryWords: Int = 25,
    val maxSummaryLines: Int = 2,
    val skipAuthors: List<String> = listOf("*[bot]@users.noreply.github.com"),
    val checkMerges: Boolean = false,
    val advice: String? = null,
    val example: List<String> = emptyList(),
    val scopes: List<String>? = null,
    val scopePattern: String = DEFAULT_SCOPE,
    val scopeDirectories: List<String> = emptyList(),
    val scopeRequired: Boolean = false,
    val collapseBlankLines: Boolean = false,
    val utf16: Boolean = false,
    val trailer: Regex = Regex(DEFAULT_TRAILER, RegexOption.DOT_MATCHES_ALL),
    val trailersAfterSubject: Boolean = false,
    val cleanup: Cleanup = Cleanup(),
    val body: BodyStyle = BodyStyle.FREE,
    val bodyRequired: Boolean = false,
    val summary: Boolean = true,
    val maxSummarySentences: Int = 1,
    val subjectStyle: SubjectStyle = SubjectStyle.CONVENTIONAL
) {
    /** The style of the body of a message: `free` text, or `bullets` after an optional summary. */
    enum class BodyStyle {
        FREE,
        BULLETS
    }

    /** The style of the subject: `conventional`, as Conventional Commits 1.0.0 defines it, or `plain` text. */
    enum class SubjectStyle {
        CONVENTIONAL,
        PLAIN
    }

    private val scope = scopes?.joinToString("|", "(", ")") { Regex.escape(it) } ?: "(?:$scopePattern)"

    private val typeAlternatives = types.joinToString("|") { Regex.escape(it) }

    val subject = Regex("""^($typeAlternatives)(\($scope\))${if (scopeRequired) "" else "?"}!?: [^ ]""")

    /** [subject] with any scope, so that a message can name the scope when only the scope is wrong. */
    val subjectWithAnyScope = Regex("""^($typeAlternatives)\([^()]*\)!?: [^ ]""")

    /** The types for a message, such as `feat, fix, or docs`. */
    val typeList: String = list(types)

    /** The allowed scopes for a message, such as `ext or repo`, or the pattern of a scope. */
    val scopeList: String = scopes?.let(::list) ?: "the pattern $scopePattern"

    /**
     * This format with [scopes] extended by the directories that [scopeDirectories] match in the worktree at [root]. A
     * pattern adds the name of each directory at its `*` that contains the rest of the pattern, so a new directory is a
     * scope.
     */
    fun withScopesOf(root: Path): CommitFormat =
        if (scopeDirectories.isEmpty()) {
            this
        } else {
            copy(scopes = (scopes.orEmpty() + scopeDirectories.flatMap { directories(root, it) }).distinct().sorted())
        }

    /** Whether a range skips the commits of the author with [email]. */
    fun skips(email: String): Boolean = skipAuthors.any { glob(it).matches(email) }

    companion object {
        private val DEFAULT_TYPES =
            listOf("feat", "fix", "docs", "refactor", "test", "build", "ci", "chore", "perf", "revert")

        /** A noun of any case without parentheses and blanks, as Conventional Commits 1.0.0 allows. */
        const val DEFAULT_SCOPE = """[^()\s]+"""

        /** A token and `: ` or ` #`, with `BREAKING CHANGE` as a token, as in the footers of Conventional Commits. */
        const val DEFAULT_TRAILER = """^(?:BREAKING CHANGE|[A-Za-z][A-Za-z0-9-]*)(?:: | #).+"""

        /** Whether [config] sets a format with a table `[commit]`. */
        fun chosen(config: Config): Boolean = config.value("commit") is Map<*, *>

        /**
         * Reads the format from the table `[commit]` of [config], with the defaults for missing keys. Fails with an
         * [IllegalArgumentException] for an unknown style of `body` or `subject`, and for a plain subject with a scope.
         */
        fun from(config: Config): CommitFormat {
            val defaults = CommitFormat()
            val body = config.string("body")?.let(::bodyStyle) ?: defaults.body
            return CommitFormat(
                types = config.strings("types") ?: defaults.types,
                maxSubject = config.int("max-subject"),
                maxLine = config.int("max-line"),
                subjectPeriod = config.bool("subject-period") ?: defaults.subjectPeriod,
                maxBullets = config.int("max-bullets", defaults.maxBullets),
                maxBulletLines = config.int("max-bullet-lines", defaults.maxBulletLines),
                maxSummaryWords = config.int("max-summary-words", defaults.maxSummaryWords),
                maxSummaryLines = config.int("max-summary-lines", defaults.maxSummaryLines),
                skipAuthors = config.strings("skip-authors") ?: defaults.skipAuthors,
                checkMerges = config.bool("check-merges") ?: defaults.checkMerges,
                advice = config.string("advice"),
                example = config.strings("example") ?: defaults.example,
                scopes = config.strings("scopes"),
                scopePattern = config.string("scope-pattern") ?: defaults.scopePattern,
                scopeDirectories = config.strings("scope-directories").orEmpty(),
                scopeRequired = config.bool("scope-required") ?: false,
                collapseBlankLines = config.bool("collapse-blank-lines") ?: false,
                utf16 = config.string("count") == "utf16",
                trailer = config.string("trailer-pattern")?.let(::Regex) ?: defaults.trailer,
                trailersAfterSubject = config.bool("trailers-after-subject") ?: false,
                cleanup = Cleanup.from(config),
                body = body,
                bodyRequired = config.bool("body-required") ?: defaults.bodyRequired,
                summary = config.bool("summary") ?: defaults.summary,
                maxSummarySentences = config.int("max-summary-sentences", defaults.maxSummarySentences),
                subjectStyle = subjectStyle(config)
            )
        }

        private fun bodyStyle(value: String): BodyStyle = style(value, "body", BodyStyle.entries)

        private fun subjectStyle(config: Config): SubjectStyle {
            val style =
                config.string("subject")?.let { style(it, "subject", SubjectStyle.entries) }
                    ?: SubjectStyle.CONVENTIONAL
            val conventional = CONVENTIONAL_KEYS.filter { config.value(it) != null }
            require(style == SubjectStyle.CONVENTIONAL || conventional.isEmpty()) {
                "[commit] subject = \"plain\" has no type and no scope, so it does not allow ${list(conventional)}."
            }
            return style
        }

        private val CONVENTIONAL_KEYS =
            listOf("types", "scopes", "scope-pattern", "scope-directories", "scope-required")

        private fun <T : Enum<T>> style(
            value: String,
            key: String,
            styles: List<T>
        ): T =
            styles.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "[commit] $key = \"$value\" is neither " +
                        styles.joinToString(" nor ") { "\"${it.name.lowercase()}\"" } + "."
                )

        private fun Config.int(
            key: String,
            default: Int
        ): Int = int(key) ?: default

        private fun list(words: List<String>): String =
            when (words.size) {
                1 -> words.single()
                2 -> words.joinToString(" or ")
                else -> words.dropLast(1).joinToString() + ", or " + words.last()
            }

        private fun glob(pattern: String): Regex = Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) })

        private fun directories(
            root: Path,
            pattern: String
        ): List<String> {
            val parts = pattern.trim('/').split('/')
            val star = parts.indexOf("*")
            require(star >= 0) { "The pattern $pattern of scope-directories has no segment *." }
            val parent = root.resolve(parts.take(star).joinToString("/"))
            val rest = parts.drop(star + 1).joinToString("/")
            if (!parent.isDirectory()) return emptyList()
            return Files.list(parent).use { children ->
                children
                    .filter { it.isDirectory() && (rest.isEmpty() || it.resolve(rest).exists()) }
                    .map { it.name }
                    .toList()
            }
        }
    }
}

/**
 * How the check cleans up a message before it checks it.
 *
 * @property commentLinesAlways whether `#` lines go from every message (`comment-lines = "always"`) or a message file
 * @property scissors whether a message file ends at the scissors line of `git commit --verbose`
 * @property trimTrailingWhitespace whether a line loses its trailing whitespace, as Git stores a message
 */
data class Cleanup(
    val commentLinesAlways: Boolean = false,
    val scissors: Boolean = true,
    val trimTrailingWhitespace: Boolean = true
) {
    companion object {
        /** Reads the keys `comment-lines`, `scissors`, and `trim-trailing-whitespace` of `[commit]`. */
        fun from(config: Config): Cleanup =
            Cleanup(
                commentLinesAlways = config.string("comment-lines") == "always",
                scissors = config.bool("scissors") ?: true,
                trimTrailingWhitespace = config.bool("trim-trailing-whitespace") ?: true
            )
    }
}
