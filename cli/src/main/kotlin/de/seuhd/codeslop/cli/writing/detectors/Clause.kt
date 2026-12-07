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
    // ADR-011 the text is a trimmed sentence of Prose.sentences that is not empty, so the split at white space gives no
    // empty word. A filter of empty words would leave a mutant that no test can kill
    private val words = text.split(SPACE).mapIndexed { index, raw -> Word(raw, index, names) }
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
        val rest = words.drop(index + 1)
        return phrases
            .subject(predicate.head, antecedent = predicate.antecedent)
            ?.takeIf {
                agrees(it, verb, predicate) &&
                    verbal(rest, words[index].closes, verb, predicate, phrases.relative(it)) &&
                    (!verb.naming || naming(rest, it))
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
        rest: List<Word>,
        closes: Boolean,
        verb: Verb,
        predicate: Predicate,
        relative: Boolean
    ): Boolean {
        val next = rest.firstOrNull()?.takeUnless { closes }
        return when (verb.form) {
            Form.PAST -> !verb.ambiguous || ((next != null || relative) && !participle(rest))
            Form.PRESENT -> if (next == null) relative && !verb.nounForm else opens(next, rest, verb, predicate)
            Form.BASE -> predicate.modal || (next != null && opens(next, rest, verb, predicate))
        }
    }

    private fun participle(rest: List<Word>): Boolean {
        val next = rest.firstOrNull() ?: return false
        val after = rest.getOrNull(1)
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
        rest: List<Word>,
        phrase: Phrase
    ): Boolean {
        val frame = untilClose(rest.takeWhile { it.lower !in PREPOSITIONS && it.lower !in COORDINATORS })
        val starts =
            frame.withIndex().count { (position, word) ->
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

private fun opens(
    next: Word,
    rest: List<Word>,
    verb: Verb,
    predicate: Predicate
): Boolean = if (verb.nounForm) next.startsObject && (predicate.antecedent || !verbFollows(rest)) else next.opensObject

private fun verbFollows(rest: List<Word>): Boolean =
    untilClose(rest.takeWhile { it.lower !in RELATIVES && it.lower !in CONJUNCTIONS }).any {
        it.lower in BE_FORMS || it.lower in MODALS
    }

private fun untilClose(words: List<Word>): List<Word> {
    val end = words.indexOfFirst { it.closes }
    return if (end < 0) words else words.take(end + 1)
}
