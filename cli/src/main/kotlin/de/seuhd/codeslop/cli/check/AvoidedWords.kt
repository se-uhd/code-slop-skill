package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.glossary.Glossary
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The words that a repository avoids in its prose, from `[vocabulary] avoid` of `code-slop.toml`, each with the text to
 * use instead (rules MD9 and CM13). A word matches in any case, as a whole word or with a plural suffix, and the words
 * of a phrase match across spaces and hyphens. Code spans, link targets, and URLs do not count, and neither do the
 * files of `[vocabulary] exclude`. A word of [exact] matches without a plural suffix, so that a glossary that avoids a
 * noun phrase does not refuse the verb that shares its spelling, as `event store` would refuse `an event stores`.
 */
class AvoidedWords(
    avoid: Map<String, String>,
    exclude: List<String> = emptyList(),
    exact: Set<String> = emptySet()
) {
    /** The avoided words with the text to use instead of each. */
    val avoided: Map<String, String> = avoid

    /** An avoided [word] that a text uses, and the text to use [instead]. */
    data class Use(
        val word: String,
        val instead: String
    )

    private val entries =
        avoid.filterKeys { it.isNotBlank() }.map { (word, instead) ->
            pattern(word, plural = word !in exact) to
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

        /**
         * The avoided words of the repository at [root] with [config]: the words of `[vocabulary] avoid`, and the rows
         * of the table of vocabulary to avoid of the glossary that `[vocabulary] glossary` names, whose scope matches
         * `[vocabulary] glossary-scope`. A row of another scope avoids a word only in one sense, which a review judges,
         * and a word that is also a term of the glossary is never avoided. The glossary itself is not checked.
         */
        fun forRepository(
            config: Config,
            root: Path?
        ): AvoidedWords {
            val own = from(config)
            val path = config.string("vocabulary.glossary")
            val file =
                if (root == null ||
                    path == null
                ) {
                    null
                } else {
                    RepositoryPaths.resolve(root, path, "[vocabulary] glossary")
                }
            if (path == null || file == null || !file.isRegularFile()) return own
            val glossary = Glossary(path, file.readText())
            val scope = Regex(config.string("vocabulary.glossary-scope") ?: GLOSSARY_SCOPE)
            val words =
                glossary.avoided
                    .filter { scope.containsMatchIn(it.scope) && !Glossary.CASE.containsMatchIn(it.scope) }
                    .flatMap { row -> row.words.map { it to row.instead } }
                    .filter { (word, _) -> word.lowercase() !in glossary.terms }
                    .toMap()
            val exclude = config.strings("vocabulary.exclude").orEmpty() + path
            return AvoidedWords(words + own.avoided, exclude, words.keys - own.avoided.keys)
        }

        /** The scope of a row of the glossary that avoids its words in every sense. */
        const val GLOSSARY_SCOPE = """^(?:Retired|Everywhere|In every sense)\b"""

        private fun pattern(
            word: String,
            plural: Boolean
        ): Regex {
            val parts = word.trim().split(Regex("""[\s-]+"""))
            val start = if (parts.first().first().isLetterOrDigit()) "(?<!$WORD_CHARACTER)" else ""
            val end =
                if (parts.last().last().isLetterOrDigit()) {
                    (if (plural) """(?:e?s)?""" else "") +
                        """(?!$WORD_CHARACTER)"""
                } else {
                    ""
                }
            return Regex(start + parts.joinToString("""[\s-]+""") { Regex.escape(it) } + end, RegexOption.IGNORE_CASE)
        }
    }
}
