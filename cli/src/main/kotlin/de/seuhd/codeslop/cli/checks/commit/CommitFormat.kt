package de.seuhd.codeslop.cli.checks.commit

import de.seuhd.codeslop.cli.config.Config

/**
 * The format of a commit message, read from the table `[commit]` of `code-slop.toml`: a Conventional Commits subject,
 * a blank line, a body of bullets, and the trailers as the last paragraph.
 *
 * @property skipAuthors globs over the author email of a commit that a range leaves out, in which only `*` is special
 * @property checkMerges whether a message file is checked while Git records a merge
 * @property advice the line that follows the violations, or null for none
 * @property example the lines of an example message, which follow [advice] with an indentation of two spaces
 */
data class CommitFormat(
    val types: List<String> = DEFAULT_TYPES,
    val maxSubject: Int = 72,
    val maxLine: Int = 72,
    val maxBullets: Int = 5,
    val maxBulletLines: Int = 2,
    val skipAuthors: List<String> = listOf("*[bot]@users.noreply.github.com"),
    val checkMerges: Boolean = false,
    val advice: String? = null,
    val example: List<String> = emptyList(),
) {
    val subject = Regex("""^(${types.joinToString("|") { Regex.escape(it) }})(\([a-z0-9-]+\))?!?: [^ ]""")

    /** The types for a message, such as `feat, fix, or docs`. */
    val typeList: String =
        when (types.size) {
            1 -> types.single()
            2 -> types.joinToString(" or ")
            else -> types.dropLast(1).joinToString() + ", or " + types.last()
        }

    /** Whether a range leaves out the commits of the author with [email]. */
    fun skips(email: String): Boolean = skipAuthors.any { glob(it).matches(email) }

    companion object {
        val DEFAULT_TYPES = listOf("feat", "fix", "docs", "refactor", "test", "build", "ci", "chore", "perf", "revert")

        /** Reads the format from the table `[commit]` of [config], with the defaults for missing keys. */
        fun from(config: Config): CommitFormat {
            val defaults = CommitFormat()
            return CommitFormat(
                types = config.strings("types") ?: defaults.types,
                maxSubject = config.int("max-subject") ?: defaults.maxSubject,
                maxLine = config.int("max-line") ?: defaults.maxLine,
                maxBullets = config.int("max-bullets") ?: defaults.maxBullets,
                maxBulletLines = config.int("max-bullet-lines") ?: defaults.maxBulletLines,
                skipAuthors = config.strings("skip-authors") ?: defaults.skipAuthors,
                checkMerges = config.bool("check-merges") ?: defaults.checkMerges,
                advice = config.string("advice"),
                example = config.strings("example") ?: defaults.example,
            )
        }

        private fun glob(pattern: String): Regex = Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) })
    }
}
