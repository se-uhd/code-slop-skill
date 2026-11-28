package de.seuhd.codeslop.cli.glossary

/**
 * The deficient definitions of a glossary that a pattern finds, after ISO 704 and `rules/ai-slop/glossary-format.md`:
 * a definition that starts with an article, holds more than one sentence, contains its term, contains the term of a
 * definition that contains its own term, or says what the concept is not. The findings are candidates, because an
 * opposite concept can have a negative definition and two definitions can name each other without a circle.
 */
object Definitions {
    /** A candidate of [kind] for the definition of [term] at [line]. */
    data class Defect(
        val kind: String,
        val term: String,
        val line: Int,
        val detail: String
    )

    fun defects(glossary: Glossary): List<Defect> {
        val parts =
            glossary.concepts.associateWith { concept ->
                concept.definition
                    .substringBefore("Note:")
                    .replace(CODE, " ")
                    .trim()
            }
        val own =
            parts.flatMap { (concept, text) ->
                listOfNotNull(
                    defect("article", concept, "starts with an article").takeIf { ARTICLE.containsMatchIn(text) },
                    defect(
                        "sentences",
                        concept,
                        "holds more than one sentence"
                    ).takeIf { SENTENCE_END.containsMatchIn(text) },
                    defect(
                        "own-term",
                        concept,
                        "contains its term"
                    ).takeIf { concept.names.any { contains(text, it) } },
                    defect(
                        "negative",
                        concept,
                        "says what the concept is not"
                    ).takeIf { NEGATIVE.containsMatchIn(text) }
                )
            }
        val mutual =
            parts.keys.flatMap { a ->
                parts.keys
                    .filter { b ->
                        a.line < b.line && b.names.any { contains(parts.getValue(a), it) } &&
                            a.names.any { contains(parts.getValue(b), it) }
                    }.map { b ->
                        Defect(
                            "mutual",
                            "${a.term} / ${b.term}",
                            a.line,
                            "and the definition of ${b.term} contain each other's term"
                        )
                    }
            }
        return (own + mutual).sortedBy { it.line }
    }

    /** Whether [text] contains [term] as whole words, in any case and with a plural suffix. */
    fun contains(
        text: String,
        term: String
    ): Boolean =
        term.isNotBlank() &&
            Regex(
                "(?<![\\p{L}\\p{N}_-])" + Regex.escape(term.trim()) + "(?:e?s)?(?![\\p{L}\\p{N}_-])",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(text)

    private fun defect(
        kind: String,
        concept: Glossary.Concept,
        detail: String
    ) = Defect(kind, concept.term, concept.line, detail)

    private val CODE = Regex("`[^`]*`")
    private val ARTICLE = Regex("""^(?:A|An|The)\s""")
    private val SENTENCE_END = Regex("""[.!?]\s+[A-Z]""")
    private val NEGATIVE = Regex("""^(?:not|no|non-)\b|\bother than\b""", RegexOption.IGNORE_CASE)
}
