package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * The format of a commit message, read from the table `[commit]` of `code-slop.toml`: a Conventional Commits subject,
 * a blank line, a body of bullets, and the trailers as the last paragraph. The body may open with a summary.
 *
 * @property skipAuthors globs over the author email of a commit that a range leaves out, in which only `*` is special
 * @property checkMerges whether a message file is checked while Git records a merge
 * @property advice the line that follows the violations, or null for none
 * @property example the lines of an example message, which follow [advice] with an indentation of two spaces
 * @property scopes the allowed scopes, or null for any scope of lowercase letters, digits, and hyphens
 * @property scopeDirectories patterns such as `internal/*` or `*/plugin.json` that add scopes, see [withScopesOf]
 * @property collapseBlankLines whether a message drops its leading blank lines and collapses each run of blank lines
 * @property utf16 whether a length counts UTF-16 code units instead of code points
 * @property trailer the pattern of a trailer line
 * @property trailersAfterSubject whether the last paragraph can be the trailers even when it is the whole body
 */
data class CommitFormat(
    val types: List<String> = DEFAULT_TYPES,
    val maxSubject: Int = 72,
    val maxLine: Int = 72,
    val maxBullets: Int = 5,
    val maxBulletLines: Int = 2,
    val maxSummaryWords: Int = 25,
    val maxSummaryLines: Int = 2,
    val skipAuthors: List<String> = listOf("*[bot]@users.noreply.github.com"),
    val checkMerges: Boolean = false,
    val advice: String? = null,
    val example: List<String> = emptyList(),
    val scopes: List<String>? = null,
    val scopeDirectories: List<String> = emptyList(),
    val scopeRequired: Boolean = false,
    val collapseBlankLines: Boolean = false,
    val utf16: Boolean = false,
    val trailer: Regex = Regex("^[A-Za-z][A-Za-z0-9-]*: .+", RegexOption.DOT_MATCHES_ALL),
    val trailersAfterSubject: Boolean = false,
    val cleanup: Cleanup = Cleanup()
) {
    private val scope = scopes?.joinToString("|", "(", ")") { Regex.escape(it) } ?: "[a-z0-9-]+"

    val subject =
        Regex(
            """^(${types.joinToString(
                "|"
            ) { Regex.escape(it) }})(\($scope\))${if (scopeRequired) "" else "?"}!?: [^ ]"""
        )

    /** The types for a message, such as `feat, fix, or docs`. */
    val typeList: String = list(types)

    /** The allowed scopes for a message, or null when any scope is allowed. */
    val scopeList: String? = scopes?.let(::list)

    /**
     * The format with the scopes of [scopeDirectories] in the worktree at [root] added to [scopes]. A pattern adds the
     * name of each directory at its `*` that holds the rest of the pattern, so that a new directory is a scope.
     */
    fun withScopesOf(root: Path): CommitFormat =
        if (scopeDirectories.isEmpty()) {
            this
        } else {
            copy(scopes = (scopes.orEmpty() + scopeDirectories.flatMap { directories(root, it) }).distinct().sorted())
        }

    /** Whether a range leaves out the commits of the author with [email]. */
    fun skips(email: String): Boolean = skipAuthors.any { glob(it).matches(email) }

    companion object {
        private val DEFAULT_TYPES =
            listOf("feat", "fix", "docs", "refactor", "test", "build", "ci", "chore", "perf", "revert")

        /** Reads the format from the table `[commit]` of [config], with the defaults for missing keys. */
        fun from(config: Config): CommitFormat {
            val defaults = CommitFormat()
            return CommitFormat(
                types = config.strings("types") ?: defaults.types,
                maxSubject = config.int("max-subject", defaults.maxSubject),
                maxLine = config.int("max-line", defaults.maxLine),
                maxBullets = config.int("max-bullets", defaults.maxBullets),
                maxBulletLines = config.int("max-bullet-lines", defaults.maxBulletLines),
                maxSummaryWords = config.int("max-summary-words", defaults.maxSummaryWords),
                maxSummaryLines = config.int("max-summary-lines", defaults.maxSummaryLines),
                skipAuthors = config.strings("skip-authors") ?: defaults.skipAuthors,
                checkMerges = config.bool("check-merges") ?: defaults.checkMerges,
                advice = config.string("advice"),
                example = config.strings("example") ?: defaults.example,
                scopes = config.strings("scopes"),
                scopeDirectories = config.strings("scope-directories").orEmpty(),
                scopeRequired = config.bool("scope-required") ?: false,
                collapseBlankLines = config.bool("collapse-blank-lines") ?: false,
                utf16 = config.string("count") == "utf16",
                trailer = config.string("trailer-pattern")?.let(::Regex) ?: defaults.trailer,
                trailersAfterSubject = config.bool("trailers-after-subject") ?: false,
                cleanup = Cleanup.from(config)
            )
        }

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
 * How a message is cleaned up before the checks.
 *
 * @property commentLinesAlways whether `#` lines leave every message (`comment-lines = "always"`) or a message file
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
