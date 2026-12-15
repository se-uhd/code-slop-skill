package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.glossary.Glossary
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The words that a repository avoids in its prose, from the table `[vocabulary.avoid]` of `code-slop.toml`, each with
 * the text to use instead (rules `no-avoided-words-in-markdown` and `no-avoided-words-in-comments`). A word or phrase
 * matches as a whole word in any case, and the words of a phrase match across spaces and hyphens. A zero-width
 * character does not hide a word. Code spans, link targets, and URLs are not prose. Only an exemption comment exempts a
 * line, as described in `docs/design.md`.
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

    /** Whether the list is empty, so that no check has to read the files of the repository. */
    val isEmpty: Boolean get() = entries.isEmpty()

    /** The avoided words that [text] uses, in their order, without a word inside a longer phrase that it also uses. */
    fun find(text: String): List<Use> = findAt(text.replace(INVISIBLE, "")).map { it.second }.distinct()

    /**
     * The avoided words that [text] uses, each with the range of its match, in their order and without a word inside a
     * longer phrase. A phrase matches across line breaks, and a space in a phrase also matches a hyphen and vice versa.
     */
    fun findAt(text: String): List<Pair<IntRange, Use>> {
        val prose =
            listOf(
                CODE,
                LINK_TARGET,
                URL
            ).fold(text) { line, pattern -> line.replace(pattern) { blank(it.value) } }
        val matches = entries.flatMap { (pattern, use) -> pattern.findAll(prose).map { it.range to use }.toList() }
        val kept = mutableListOf<Pair<IntRange, Use>>()
        for ((range, use) in matches.sortedByDescending { it.first.last - it.first.first }) {
            if (kept.none { range.first >= it.first.first && range.last <= it.first.last }) kept += range to use
        }
        return kept.sortedBy { it.first.first }
    }

    private fun blank(text: String): String = " ".repeat(text.length)

    companion object {
        private val CODE = Regex("`+[^`]*`+")
        private val LINK_TARGET = Regex("""]\([^)]*\)""")
        private val URL = Regex("""\bhttps?://\S+""")
        private val INVISIBLE = Regex("[\u200B-\u200D\u2060\uFEFF]")
        private const val GLOSSARY_KEY = "[vocabulary] glossary"
        private const val WORD_CHARACTER = """[\p{L}\p{N}_]"""

        /** Reads the avoided words from [config]. */
        fun from(config: Config): AvoidedWords =
            AvoidedWords(
                (config.value("vocabulary.avoid") as? Map<*, *>).orEmpty().entries.associate {
                    it.key.toString() to it.value.toString()
                }
            )

        /**
         * The words of [from], plus the words of each row whose scope matches `[vocabulary] glossary-scope`, in the
         * glossary that `[vocabulary] glossary` names below [root]. Such a row avoids a word in every sense, and a term
         * of the glossary is never avoided.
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

        /**
         * The path of the glossary that `[vocabulary] glossary` names below [root], with the lowercase words of its
         * table of avoided words. The glossary defines these words, so its own text names them.
         */
        fun glossaryWords(
            config: Config,
            root: Path?
        ): Pair<String, Set<String>>? {
            val path = config.string("vocabulary.glossary") ?: return null
            val file = root?.let { RepositoryPaths.resolve(it, path, GLOSSARY_KEY) }?.takeIf { it.isRegularFile() }
            val words =
                file?.let {
                    Glossary(path, it.readText())
                        .avoided
                        .flatMap { row ->
                            row.words
                        }.map(String::lowercase)
                }
            return words?.let { Path.of(path).normalize().invariantSeparatorsPathString to it.toSet() }
        }

        /** The scope of a glossary row that avoids its words in every sense: the retired vocabulary of ai-slop. */
        const val GLOSSARY_SCOPE = """^Retired\b"""

        private fun pattern(word: String): Regex {
            val parts = word.trim().split(Regex("""[\s-]+""")).filter { it.isNotEmpty() }
            val start = if (parts.first().first().isLetterOrDigit()) "(?<!$WORD_CHARACTER)" else ""
            val end = if (parts.last().last().isLetterOrDigit()) "(?!$WORD_CHARACTER)" else ""
            return Regex(start + parts.joinToString("""[\s-]+""") { Regex.escape(it) } + end, RegexOption.IGNORE_CASE)
        }
    }
}
