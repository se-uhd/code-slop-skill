package de.seuhd.codeslop.cli.writing.detectors

internal class Phrases(
    private val words: List<Word>,
    private val lexicon: Lexicon
) {
    fun subject(
        head: Int,
        hops: Int = 0,
        antecedent: Boolean = false
    ): Phrase? {
        val phrase =
            phrase(head)?.takeIf {
                it.determined || named(it) ||
                    (plural(it) && !relative(it) && words.getOrNull(it.start - 1)?.lower !in PERSONAL_PRONOUNS)
            } ?: return null
        val before = words.getOrNull(phrase.start - 1)
        return if (antecedent) {
            phrase.takeUnless { before?.lower in PREPOSITIONS }
        } else if (before != null && before.lower in PREPOSITIONS && !before.closes) {
            subject(phrase.start - 2, hops + 1).takeIf { hops < MAX_HOPS }
        } else {
            phrase.takeIf {
                before == null || before.closes || (before.function && before.lower !in AUXILIARIES) || adverb(before)
            }
        }
    }

    fun adverb(word: Word): Boolean =
        word.lower in ADVERBS ||
            (
                word.lower.endsWith("ly") && word.lower.length > MIN_ADVERB && word.lower !in NOT_ADVERBS &&
                    lexicon.classes(listOf(word.lower)) == null
            )

    fun relative(phrase: Phrase): Boolean = words.getOrNull(phrase.start - 1)?.lower in RELATIVES

    fun plural(phrase: Phrase): Boolean =
        words[phrase.head].plural || (coordinated(phrase) != null && words[phrase.start - 1].lower == "and")

    fun named(phrase: Phrase): Boolean = words[phrase.head].let { it.placeholder || it.name || it.identifier }

    fun coordinated(phrase: Phrase): Phrase? =
        phrase(phrase.start - 2)?.takeIf {
            words[phrase.start - 1].lower in COORDINATORS && !words[it.head].closes &&
                (it.determined || named(it) || plural(it))
        }

    fun namedBefore(phrase: Phrase): Boolean =
        (phrase.start until phrase.head).any { words[it].let { word -> word.name || word.identifier } }

    private fun phrase(head: Int): Phrase? =
        words.getOrNull(head)?.takeIf(::noun)?.let {
            var start = head
            while (head - start < MAX_PHRASE && joins(start - 1) && !words[start].determiner) start--
            if (start < head && words[start].lower in RELATIVES && words.getOrNull(start - 1)?.content == true) {
                start++
            }
            if (words[start].determiner && words.getOrNull(start - 1)?.lower in PREDETERMINERS) start--
            Phrase(start, head, determined = start < head && determines(words[start], words[head])).takeIf { phrase ->
                (phrase.start until head).none { index -> words[index].plural } &&
                    !(words[phrase.start].lower in SINGULAR_DETERMINERS && words[head].plural)
            }
        }

    private fun determines(
        determiner: Word,
        head: Word
    ): Boolean = determiner.determiner && (!determiner.number || determiner.lower in SINGULAR_NUMBERS || head.plural)

    private fun noun(word: Word): Boolean =
        (!word.function || word.placeholder) && word.lower.any(Char::isLetter) && word.lower !in ATTRIBUTIVE &&
            lexicon.verb(word.lower)?.form.let { it == null || it == Form.BASE } && !word.adjectival

    private fun joins(index: Int): Boolean {
        val word = words.getOrNull(index) ?: return false
        return !word.closes && !words[index + 1].opens &&
            (word.determiner || !word.function || word.placeholder || word.lower in ATTRIBUTIVE)
    }

    private companion object {
        const val MAX_HOPS = 3
        const val MAX_PHRASE = 5
        const val MIN_ADVERB = 4
    }
}
