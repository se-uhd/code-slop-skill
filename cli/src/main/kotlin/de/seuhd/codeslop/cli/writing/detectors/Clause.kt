package de.seuhd.codeslop.cli.writing.detectors

internal class Predicate(
    val head: Int,
    val modal: Boolean,
    val antecedent: Boolean
)

internal class Clause(
    text: String,
    private val lexicon: Lexicon,
    names: Set<String>
) {
    private val words =
        text.split(SPACE).filter { it.isNotEmpty() }.mapIndexed { index, raw -> Word(raw, index, names) }
    private val phrases = Phrases(words, lexicon)

    fun cases(): List<Case> =
        words.indices.mapNotNull { index ->
            words[index]
                .takeUnless { it.name || it.identifier }
                ?.let { lexicon.verb(it.lower) }
                ?.let { case(index, it) }
        }

    private fun case(
        index: Int,
        verb: Verb
    ): Case? {
        val predicate = predicate(index, verb) ?: return null
        return phrases
            .subject(predicate.head, antecedent = predicate.antecedent)
            ?.takeIf {
                agrees(it, verb, predicate) && verbal(index, verb, predicate, phrases.relative(it)) &&
                    (!verb.naming || naming(index, it))
            }?.let { phrase ->
                val subject = subjectOf(phrase, predicate.head)
                val other = phrases.coordinated(phrase)?.let { subjectOf(it, it.head).classes }
                val classes =
                    when {
                        other == null -> subject.classes
                        other.isEmpty() || subject.classes.isEmpty() -> emptySet()
                        else -> subject.classes + other
                    }
                lexicon.judge(subject.copy(classes = classes), verb)
            }
    }

    private fun predicate(
        index: Int,
        verb: Verb
    ): Predicate? {
        val before = skip(index - 1)
        val modal = words.getOrNull(before)?.lower in MODALS
        val word = if (modal) skip(before - 1) else before
        val antecedent = words.getOrNull(word)?.lower in RELATIVES
        val head = if (antecedent) word - 1 else word
        return Predicate(head, modal, antecedent).takeIf {
            head >= 0 && !words[head].closes && (verb.form == Form.BASE || !modal)
        }
    }

    private fun skip(from: Int): Int {
        var index = from
        while (index >= 0 && phrases.adverb(words[index])) index--
        return index
    }

    private fun verbal(
        index: Int,
        verb: Verb,
        predicate: Predicate,
        relative: Boolean
    ): Boolean {
        val next = words.getOrNull(index + 1)
        val stop = next == null || words[index].closes
        val opens = opensObject(words, index, verb, predicate.antecedent)
        return when (verb.form) {
            Form.PAST -> !verb.ambiguous || ((!stop || relative) && !participle(index))
            Form.PRESENT -> if (stop) relative && !verb.nounForm else opens
            Form.BASE -> predicate.modal || (!stop && opens)
        }
    }

    private fun participle(index: Int): Boolean {
        val next = words.getOrNull(index + 1) ?: return false
        val after = words.getOrNull(index + 2)
        val preposition =
            next.lower in PREPOSITIONS && (next.lower != "to" || after == null || after.determiner || after.label)
        return preposition || next.label || (next.content && !next.adjectival)
    }

    private fun agrees(
        phrase: Phrase,
        verb: Verb,
        predicate: Predicate
    ): Boolean =
        when (verb.form) {
            Form.BASE -> predicate.modal || phrases.plural(phrase)
            Form.PRESENT -> !phrases.plural(phrase)
            Form.PAST -> true
        }

    private fun naming(
        index: Int,
        phrase: Phrase
    ): Boolean {
        val frame = words.drop(index + 1).takeWhile { it.lower !in PREPOSITIONS && it.lower !in COORDINATORS }
        val end = frame.indexOfFirst { it.closes }.let { if (it < 0) frame.size else it + 1 }
        val starts =
            frame.take(end).withIndex().count { (position, word) ->
                val previous = frame.getOrNull(position - 1)
                (word.determiner || word.pronoun || word.label) &&
                    (previous == null || previous.content || previous.pronoun)
            }
        return starts >= 2 || (starts == 1 && phrases.relative(phrase))
    }

    private fun subjectOf(
        phrase: Phrase,
        last: Int
    ): Subject {
        val head = words[phrase.head]
        val partitive =
            head.lower in PARTITIVES && words.getOrNull(phrase.head + 1)?.lower == "of" && last > phrase.head
        val noun = phrase.head - 1
        val marked =
            phrases.named(phrase) || '-' in head.lower || lexicon.appositive(head.lower, words.getOrNull(noun)?.lower)
        val apposition = marked && noun >= phrase.start && lexicon.classes(lowers(phrase.start, noun)) != null
        val named = head.placeholder || head.name || head.identifier || phrases.namedBefore(phrase)
        return when {
            partitive -> listed(last, last)
            apposition -> listed(phrase.start, noun)
            named -> Subject(head.text, emptySet())
            else -> listed(phrase.start, phrase.head)
        }
    }

    private fun listed(
        start: Int,
        end: Int
    ): Subject = Subject("\"${words[end].text}\"", lexicon.classes(lowers(start, end)).orEmpty())

    private fun lowers(
        start: Int,
        end: Int
    ): List<String> = (start..end).map { words[it].lower }

    private companion object {
        private val SPACE = Regex("""\s+""")
    }
}

private fun opensObject(
    words: List<Word>,
    index: Int,
    verb: Verb,
    antecedent: Boolean
): Boolean {
    val next = words.getOrNull(index + 1) ?: return false
    return if (verb.nounForm) next.startsObject && (antecedent || !verbFollows(words, index)) else next.opensObject
}

private fun verbFollows(
    words: List<Word>,
    index: Int
): Boolean {
    val rest = words.drop(index + 1)
    val clause = rest.takeWhile { it.lower !in RELATIVES && it.lower !in CONJUNCTIONS }
    val end = clause.indexOfFirst { it.closes }.let { if (it < 0) clause.size else it + 1 }
    return clause.take(end).any { it.lower in BE_FORMS || it.lower in MODALS }
}
