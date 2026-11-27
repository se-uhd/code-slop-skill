package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Glob

/**
 * The words that a repository avoids in its prose, from `[vocabulary] avoid` of `code-slop.toml`, each with the text
 * to use instead (rules MD9 and CM13). A word matches in any case, as a whole word or with a plural suffix, and the
 * words of a phrase match across spaces and hyphens. Code spans, link targets, and URLs do not count, and neither do
 * the files of `[vocabulary] exclude`.
 */
class AvoidedWords(
    avoid: Map<String, String>,
    exclude: List<String> = emptyList()
) {
    /** An avoided [word] that a text uses, and the text to use [instead]. */
    data class Use(
        val word: String,
        val instead: String
    )

    private val entries =
        avoid.filterKeys { it.isNotBlank() }.map { (word, instead) ->
            pattern(word) to
                Use(word, instead.trim().trimEnd('.'))
        }
    private val excluded = exclude.map(::Glob)

    /** The avoided words that [text] uses, in their order, without a word inside a longer phrase that it also uses. */
    fun find(text: String): List<Use> {
        val prose = text.replace(CODE, " ").replace(LINK_TARGET, "]").replace(URL, " ")
        val matches = entries.flatMap { (pattern, use) -> pattern.findAll(prose).map { it.range to use }.toList() }
        val kept = mutableListOf<Pair<IntRange, Use>>()
        for ((range, use) in matches.sortedByDescending { it.first.last - it.first.first }) {
            if (kept.none { range.first >= it.first.first && range.last <= it.first.last }) kept += range to use
        }
        return kept.sortedBy { it.first.first }.map { it.second }.distinct()
    }

    /** Whether the file at [path], relative to the root of the repository, is checked. */
    fun checks(path: String): Boolean = entries.isNotEmpty() && excluded.none { it.matches(path) }

    companion object {
        private val CODE = Regex("`+[^`]*`+")
        private val LINK_TARGET = Regex("""]\([^)]*\)""")
        private val URL = Regex("""\bhttps?://\S+""")
        private const val WORD_CHARACTER = """[\p{L}\p{N}_]"""

        /** The avoided words of the repository with [config]. */
        fun from(config: Config): AvoidedWords =
            AvoidedWords(
                (config.value("vocabulary.avoid") as? Map<*, *>).orEmpty().entries.associate {
                    it.key.toString() to it.value.toString()
                },
                config.strings("vocabulary.exclude").orEmpty()
            )

        private fun pattern(word: String): Regex {
            val parts = word.trim().split(Regex("""[\s-]+"""))
            val start = if (parts.first().first().isLetterOrDigit()) "(?<!$WORD_CHARACTER)" else ""
            val end = if (parts.last().last().isLetterOrDigit()) """(?:e?s)?(?!$WORD_CHARACTER)""" else ""
            return Regex(start + parts.joinToString("""[\s-]+""") { Regex.escape(it) } + end, RegexOption.IGNORE_CASE)
        }
    }
}
