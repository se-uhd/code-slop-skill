package de.seuhd.codeslop.cli.glossary

/**
 * The deficient definitions of a glossary that a pattern finds, after ISO 704 and `rules/ai-slop/glossary-format.md`.
 * A definition is deficient when its first sentence starts with an article in any case, is not the whole definition,
 * contains its term, or defines the concept by what it is not. Two definitions are deficient when their first sentences
 * contain each other's term. The findings are candidates, because an opposite concept can have a negative definition,
 * and two definitions can name each other without being circular.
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
        val statements = glossary.concepts.associateWith { statement(it.definition) }
        val all = glossary.concepts.flatMap { it.names }.distinct()
        val own =
            statements.flatMap { (concept, statement) ->
                val (head, first) = statement
                listOfNotNull(
                    defect("article", concept, "starts with an article").takeIf { ARTICLE.containsMatchIn(first) },
                    defect("sentences", concept, "holds more than one sentence").takeIf { first != head },
                    defect("own-term", concept, "contains its term").takeIf { mentions(first, concept.names, all) },
                    defect("negative", concept, "defines the concept by what it is not").takeIf {
                        NEGATIVE.containsMatchIn(first.replace(ARTICLE, ""))
                    }
                )
            }
        val concepts = statements.keys.toList()
        val mutual =
            concepts.flatMapIndexed { index, a ->
                concepts
                    .drop(index + 1)
                    .filter { b ->
                        a.names.none { it in b.names } &&
                            mentions(statements.getValue(a).second, b.names, all) &&
                            mentions(statements.getValue(b).second, a.names, all)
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

    /**
     * The part of [definition] before its first note, and the first sentence of that part, both without code spans
     * and emphasis, as `statement` in `scan_glossary.py` of ai-slop splits them. An abbreviation such as `e.g.` does
     * not end a sentence.
     */
    fun statement(definition: String): Pair<String, String> {
        val head =
            plain(NOTE.split(definition, 2).first().replace(CODE, " "))
                .split(SPACE)
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        val protected = ABBREVIATION.replace(head) { it.value.replace('.', '\u0000') }
        val end = SENTENCE_BREAK.find(protected.trimEnd('.'))
        return head to if (end == null) head else head.substring(0, end.range.first + 1)
    }

    /**
     * Whether [text] contains one of [terms] as whole words, outside the longer terms of [all] that contain it, such
     * as `tag` in `release tag`, as `mentions` of `scan_glossary.py` of ai-slop finds them.
     */
    fun mentions(
        text: String,
        terms: List<String>,
        all: List<String>
    ): Boolean {
        val patterns = terms.filter { it.isNotBlank() }.map(::pattern)
        val longer = all.filter { it !in terms && patterns.any { pattern -> pattern.containsMatchIn(it) } }
        val rest = longer.sortedByDescending { it.length }.fold(text) { left, term -> pattern(term).replace(left, " ") }
        return patterns.any { it.containsMatchIn(rest) }
    }

    /** Whether [text] contains [term] as whole words, in any case and with a plural suffix. */
    fun contains(
        text: String,
        term: String
    ): Boolean = term.isNotBlank() && pattern(term).containsMatchIn(text)

    private fun pattern(term: String): Regex {
        val parts = term.trim().split(PARTS).filter { it.isNotEmpty() }
        val plural = if (parts.lastOrNull()?.lastOrNull()?.isLetter() == true) "(?:e?s)?" else ""
        val acronym = term.count { it.isUpperCase() } >= 2 && term.none { it.isLowerCase() }
        val body = parts.joinToString("""[\s-]+""") { Regex.escape(it) } + plural
        return Regex(
            """(?<![\p{L}\p{N}_-])$body(?![\p{L}\p{N}_-])""",
            if (acronym) emptySet() else setOf(RegexOption.IGNORE_CASE)
        )
    }

    private fun plain(text: String): String =
        text
            .replace("`", "")
            .replace("*", "")
            .replace("__", "")
            .replace(EMPHASIS, "")
            .trim()

    private fun defect(
        kind: String,
        concept: Glossary.Concept,
        detail: String
    ) = Defect(kind, concept.term, concept.line, detail)

    private val CODE = Regex("`[^`]*`")
    private val ARTICLE = Regex("""^(?:a|an|the)\s""", RegexOption.IGNORE_CASE)
    private val NOTE = Regex("""(?:^|(?<=[.!?])\s+)Note:""")
    private val ABBREVIATION = Regex("""\b(?:e\.g|i\.e|etc|vs|cf)\.""", RegexOption.IGNORE_CASE)
    private val SENTENCE_BREAK = Regex("""[.!?]["')\]]?\s+(?=[A-Z0-9"'(\[])""")
    private val EMPHASIS = Regex("""(?<!\w)_|_(?!\w)""")
    private val SPACE = Regex("""\s+""")
    private val PARTS = Regex("""[\s-]+""")
    private val NEGATIVE = Regex("""^(?:not|no|non-)\b|\bother than\b""", RegexOption.IGNORE_CASE)
}
