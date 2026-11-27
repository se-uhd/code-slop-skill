package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation

/**
 * Checks the text of a repository against its glossary, as `rules/ai-slop/glossary-format.md` and the method of the
 * repository glossary of ai-slop describe it. A violation is an avoided word that is also a term, or a use of a word
 * that a row avoids in every sense, which [scope] tells from a row that names one sense. The notes list the uses of a
 * word avoided in one sense and the identifiers that contain an avoided word. They also list the most used phrases that
 * share the head noun of a term, the most used compounds without an entry, and the definitions that ISO 704 rejects.
 */
class GlossaryCheck(
    private val glossary: Glossary,
    private val terms: Terms,
    private val scope: Regex = Regex(AvoidedWords.GLOSSARY_SCOPE),
    private val minUses: Int = DEFAULT_MIN_USES
) {
    /** A compound of the words of identifiers with its uses in prose, its identifiers, and its status. */
    data class Term(
        val term: String,
        val uses: Int,
        val identifiers: Int,
        val files: Int,
        val status: String,
        val first: String
    ) {
        override fun toString(): String = "$term\t$uses\t$identifiers\t$files\t$status\t$first"
    }

    private val prose = terms.lines.filter { it.path != glossary.path }
    private val candidates = GlossaryCandidates(glossary, terms, minUses)

    /** The lines of [prose] by each run of one to three words that they hold, in lowercase. */
    private val index: Map<String, List<Terms.Line>> by lazy {
        prose
            .flatMap { line ->
                val words = WORD.findAll(line.text.lowercase()).map { it.value }.toList()
                (1..MAX_WORDS).flatMap { size -> words.windowed(size).map { it.joinToString(" ") } }.distinct().map {
                    it to
                        line
                }
            }.groupBy({ it.first }, { it.second })
    }

    /** The lines that use [term], also with a plural suffix. */
    private fun uses(term: String): List<Terms.Line> {
        val key = WORD.findAll(term.lowercase()).joinToString(" ") { it.value }
        return (index[key].orEmpty() + index["${key}s"].orEmpty() + index["${key}es"].orEmpty()).distinct()
    }

    fun check(): CheckResult {
        val termAvoided =
            glossary.avoided
                .flatMap { row ->
                    row.words.filter { term(it, row) }.map { row to it }
                }.map { (row, word) ->
                    Violation(
                        glossary.path,
                        row.line,
                        "lists \"$word\" as vocabulary to avoid, which is also a term. $TERM_AVOIDED"
                    )
                }
        val uses =
            glossary.avoided.flatMap { row ->
                val words = row.words.filter { it.lowercase() !in glossary.terms }
                val avoided = AvoidedWords(words.associateWith { row.instead }, exact = words.toSet())
                prose
                    .flatMap { line ->
                        avoided.find(line.text).map { line to it }
                    }.map { (line, use) -> Triple(row, line, use) }
            }
        val every = uses.filter { (row, _, _) -> everySense(row) }
        val violations =
            every.map { (row, line, use) ->
                Violation(
                    line.path,
                    line.line,
                    "uses \"${use.word}\", which ${place(row.line)} avoids. Use instead: ${row.instead.trimEnd('.')}."
                )
            }
        val inOneSense =
            (uses - every.toSet()).map { (row, line, use) ->
                "${line.path}:${line.line}: candidate: uses \"${use.word}\", which ${place(row.line)} avoids in one " +
                    "sense: ${row.scope}"
            }
        return CheckResult(
            violations = termAvoided + violations,
            notes =
                inOneSense + candidates.identifiers() + candidates.headNouns(index) + undefined() +
                    candidates.definitions()
        )
    }

    /** The compounds of the identifiers that the prose uses, and the terms of the glossary, by their uses in prose. */
    fun terms(): List<Term> {
        val compounds = compounds()
        val names =
            glossary.concepts.flatMap { concept ->
                concept.names.map {
                    it.lowercase() to
                        if (it == concept.term) "term" else "variant"
                }
            }
        val avoided = glossary.avoided.flatMap { it.words }.map { it.lowercase() to "avoided" }
        val statuses = (avoided + names).toMap()
        return (compounds.keys + statuses.keys)
            .distinct()
            .mapNotNull { term ->
                val found = uses(term)
                val ids = compounds[term].orEmpty()
                val status = statuses[term] ?: "new"
                if (status == "new" && found.size < minUses) return@mapNotNull null
                Term(
                    term,
                    found.size,
                    ids.map { it.name }.distinct().size,
                    (found.map { it.path } + ids.map { it.path }).distinct().size,
                    status,
                    (
                        found.firstOrNull()?.let { "${it.path}:${it.line}" }
                            ?: ids.firstOrNull()?.let { "${it.path}:${it.line}" }
                    ).orEmpty()
                )
            }.sortedWith(compareByDescending<Term> { it.uses }.thenBy { it.term })
    }

    private fun place(line: Int): String = "${glossary.path}:$line"

    /** Whether [word] of [row] is a term, in its spelling when the row avoids one spelling of capitals. */
    private fun term(
        word: String,
        row: Glossary.Avoided
    ): Boolean =
        if (Glossary.CASE.containsMatchIn(row.scope)) {
            glossary.concepts.any { word in it.names }
        } else {
            word.lowercase() in glossary.terms
        }

    private fun everySense(row: Glossary.Avoided): Boolean =
        scope.containsMatchIn(row.scope) && !Glossary.CASE.containsMatchIn(row.scope)

    private fun undefined(): List<String> =
        terms().filter { it.status == "new" && it.identifiers > 0 }.take(MAX_UNDEFINED).map {
            "${it.first}: candidate: \"${it.term}\" has ${it.uses} uses in prose and ${it.identifiers} " +
                "identifiers, and ${glossary.path} has no entry for it"
        }

    /**
     * The compounds of two and three words of the identifiers that hold more than one word. A plural merges into its
     * singular when the singular is a compound or a name of the glossary too.
     */
    private fun compounds(): Map<String, List<Terms.Identifier>> {
        val raw =
            terms.identifiers
                .filter { it.words.size > 1 }
                .flatMap { id ->
                    (2..minOf(MAX_WORDS, id.words.size)).flatMap { size ->
                        id.words.windowed(size).map {
                            it.joinToString(" ") to
                                id
                        }
                    }
                }.filter { (compound, _) -> compound.split(' ').none { it in STOPWORDS } }
                .groupBy({ it.first }, { it.second })
        val known = raw.keys + glossary.terms
        return raw.entries
            .groupBy({ (compound, _) -> singular(compound, known) }, { it.value })
            .mapValues { (_, lists) -> lists.flatten() }
    }

    private fun singular(
        compound: String,
        known: Set<String>
    ): String =
        listOf(compound.removeSuffix("es"), compound.removeSuffix("s")).firstOrNull { it != compound && it in known }
            ?: compound

    companion object {
        const val DEFAULT_MIN_USES = 2
        private const val TERM_AVOIDED = "Remove it from the row, and state the distinction in a note of the term."
        private const val MAX_WORDS = 3

        /** The phrases per term that share its head noun, and the compounds without an entry, that a check lists. */
        internal const val MAX_PHRASES = 5
        private const val MAX_UNDEFINED = 100
        private val WORD = Regex("""[a-z][a-z0-9]*""")
        internal val STOPWORDS =
            setOf(
                "a",
                "an",
                "the",
                "of",
                "in",
                "on",
                "at",
                "to",
                "for",
                "by",
                "with",
                "from",
                "and",
                "or",
                "is",
                "are",
                "be",
                "this",
                "that",
                "these",
                "those",
                "its",
                "it",
                "each",
                "every",
                "any",
                "all",
                "no",
                "not",
                "one",
                "two",
                "same",
                "other",
                "new",
                "old",
                "first",
                "last",
                "next",
                "own",
                "get",
                "set",
                "has",
                "as",
                "if",
                "which",
                "what",
                "when",
                "where",
                "how",
                "than",
                "then",
                "so",
                "such",
                "more",
                "most",
                "less",
                "per"
            )
    }
}
