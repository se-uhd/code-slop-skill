package de.seuhd.codeslop.cli.glossary

/**
 * The candidates of [GlossaryCheck] that a review judges and no check decides. They are the identifiers that contain
 * an avoided word, the phrases that share the head noun of a term, and the definitions that ISO 704 rejects.
 */
internal class GlossaryCandidates(
    private val glossary: Glossary,
    private val terms: Terms,
    private val minUses: Int
) {
    fun identifiers(): List<String> {
        val avoided =
            glossary.avoided
                .flatMap { it.words }
                .map { it.lowercase() }
                .filter { it !in glossary.terms }
                .toSet()
        return terms.identifiers
            .filter { id -> avoided.any { word -> contains(id.words, word.split(Regex("""[\s-]+"""))) } }
            .groupBy { it.name }
            .map { (name, uses) ->
                val first = uses.first()
                "${first.path}:${first.line}: candidate: the identifier $name (${uses.size} uses) contains a word " +
                    "that ${glossary.path} avoids"
            }
    }

    fun headNouns(index: Map<String, List<Terms.Line>>): List<String> {
        val names = glossary.terms
        return glossary.concepts
            .flatMap { concept ->
                concept.names.filter { it.trim().contains(' ') }.flatMap { name ->
                    val head =
                        name
                            .trim()
                            .split(' ')
                            .last()
                            .lowercase()
                    index.entries
                        .filter { (key, _) ->
                            val parts = key.split(' ')
                            parts.size == 2 && (parts[1] == head || parts[1] == "${head}s") &&
                                parts[0] !in GlossaryCheck.STOPWORDS &&
                                "${parts[0]} $head" !in names && !name.lowercase().endsWith("${parts[0]} $head")
                        }.filter { it.value.size >= minUses }
                        .sortedByDescending { it.value.size }
                        .take(GlossaryCheck.MAX_PHRASES)
                        .map { (phrase, lines) ->
                            val first = lines.first()
                            val uses = lines.size
                            "${first.path}:${first.line}: candidate: \"$phrase\" ($uses uses) shares the head noun " +
                                "of the term \"${concept.term}\" of ${glossary.path}:${concept.line}"
                        }
                }
            }.distinct()
    }

    fun definitions(): List<String> =
        Definitions.defects(glossary).map {
            "${glossary.path}:${it.line}: candidate: the definition of ${it.term} ${it.detail} (${it.kind})"
        }

    private fun contains(
        words: List<String>,
        phrase: List<String>
    ): Boolean = phrase.isNotEmpty() && words.windowed(phrase.size).any { it == phrase.map(String::lowercase) }
}
