package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.glossary.Glossary
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The words that a repository avoids in its prose, from the table `[vocabulary.avoid]` of `code-slop.toml`, each with
 * the text to use instead (rules MD9 and CM13). A word or a phrase matches as a whole word in any case, and the words
 * of a phrase match across any space. Code spans, link targets, and URLs are not prose. Only an exemption comment
 * exempts a line, and `docs/design.md` describes the mechanism.
 */
class AvoidedWords(
    avoid: Map<String, String>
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
            pattern(word) to Use(word.trim(), instead.trim().trimEnd('.'))
        }

    /** Whether the repository avoids no word, so that no check needs to read its files. */
    val isEmpty: Boolean get() = entries.isEmpty()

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

    companion object {
        private val CODE = Regex("`+[^`]*`+")
        private val LINK_TARGET = Regex("""]\([^)]*\)""")
        private val URL = Regex("""\bhttps?://\S+""")
        private const val GLOSSARY_KEY = "[vocabulary] glossary"
        private const val WORD_CHARACTER = """[\p{L}\p{N}_]"""

        /** The avoided words of the repository with [config]. */
        fun from(config: Config): AvoidedWords =
            AvoidedWords(
                (config.value("vocabulary.avoid") as? Map<*, *>).orEmpty().entries.associate {
                    it.key.toString() to it.value.toString()
                }
            )

        /**
         * The words of [from], and the rows of the glossary of `[vocabulary] glossary` below [root] with a scope that
         * matches `[vocabulary] glossary-scope`, which avoid a word in every sense. A term is never avoided.
         */
        fun forRepository(
            config: Config,
            root: Path?
        ): AvoidedWords {
            val own = from(config)
            val path = config.string("vocabulary.glossary")
            val file = if (root == null || path == null) null else RepositoryPaths.resolve(root, path, GLOSSARY_KEY)
            if (path == null || file == null || !file.isRegularFile()) return own
            val glossary = Glossary(path, file.readText())
            val scope = Regex(config.string("vocabulary.glossary-scope") ?: GLOSSARY_SCOPE)
            val words =
                glossary.avoided
                    .filter { scope.containsMatchIn(it.scope) && !Glossary.CASE.containsMatchIn(it.scope) }
                    .flatMap { row -> row.words.map { it to row.instead } }
                    .filter { (word, _) -> word.lowercase() !in glossary.terms }
                    .toMap()
            return AvoidedWords(words + own.avoided)
        }

        /** The scope of a row of the glossary that avoids its words in every sense. */
        const val GLOSSARY_SCOPE = """^(?:Retired|Everywhere|In every sense)\b"""

        private fun pattern(word: String): Regex {
            val parts = word.trim().split(Regex("""\s+"""))
            val start = if (parts.first().first().isLetterOrDigit()) "(?<!$WORD_CHARACTER)" else ""
            val end = if (parts.last().last().isLetterOrDigit()) "(?!$WORD_CHARACTER)" else ""
            return Regex(start + parts.joinToString("""\s+""") { Regex.escape(it) } + end, RegexOption.IGNORE_CASE)
        }
    }
}
