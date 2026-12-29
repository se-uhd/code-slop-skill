package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span

/**
 * A phrase from a string literal of the production code, and whether the code adds a value [before] or [after] it, as
 * a template does. [next] is the phrase after the next value in the same template, such as `files` in `sent $n files`.
 */
data class Phrase(
    val text: String,
    val before: Boolean = false,
    val after: Boolean = false,
    val next: String? = null
)

/** Splits string literals into phrases of words, so that the rules can compare test text with production text. */
object Phrases {
    private const val UNSPACED = """\p{IsHan}\p{IsHiragana}\p{IsKatakana}"""
    private val placeholder =
        Regex("""\$\{(?:(?!\$\{)[^}])*+}|\$\w+|%[-+ #0-9.]*[a-zA-Z]|\{\d*}|\\[nrt]|\n""")
    private val word =
        Regex("""[$UNSPACED]+|(?<![^\s$UNSPACED])(?=[^\s$UNSPACED]*[\p{L}&&[^$UNSPACED]])[^\s$UNSPACED]++""")
    private val unspaced = Regex("""[$UNSPACED]+""")

    /**
     * The phrases in the string literals of the production file [file], without its documentation. A phrase is open on
     * each side where a placeholder, an interpolation, or a `+` adds a value to build a longer text.
     */
    fun of(file: SourceFile): List<Phrase> {
        val tokens = file.tokens
        val parts = file.parts.associateBy { it.content }
        val following =
            file.parts
                .groupBy { it.template }
                .values
                .flatMap { template -> template.sortedBy { it.content.start }.zipWithNext() }
                .associate { [part, next] -> part.content to next.content }
        val pieces = { span: Span ->
            file.text
                .substring(span.range)
                .split(placeholder)
                .map(::normalize)
        }
        return (file.strings - file.documentation).flatMap { span ->
            val part = parts[span]
            val literal = tokens.literals.of(maxOf(tokens.indexAt(span.start + 1) - 1, 0))
            val before =
                part?.let { it.content.start > it.template.start } == true || tokens.isSymbol(literal.first - 1, "+")
            val after = part?.let { it.content.end < it.template.end } == true || tokens.isSymbol(literal.last + 1, "+")
            phrases(pieces(span), before, after, following[span]?.let { pieces(it).first() })
        }
    }

    /**
     * The phrases of [value], a value from a data file. A placeholder splits the value and opens the phrases on both
     * sides of the placeholder, as in a string literal.
     */
    fun ofValue(value: String): List<Phrase> =
        phrases(value.split(placeholder).map(::normalize), before = false, after = false, later = null)

    private fun phrases(
        pieces: List<String>,
        before: Boolean,
        after: Boolean,
        later: String?
    ): List<Phrase> =
        pieces.mapIndexedNotNull { index, piece ->
            piece.takeIf { it.isNotEmpty() }?.let { text ->
                val next = (if (index < pieces.lastIndex) pieces[index + 1] else later)?.takeIf { it.isNotEmpty() }
                Phrase(text, before = before || index > 0, after = after || index < pieces.lastIndex, next)
            }
        }

    /** [text] with its whitespace collapsed and trimmed. */
    fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** Whether [text] contains [part] at word boundaries, so that `in theory` does not contain `in the`. */
    fun contains(
        text: String,
        part: String
    ): Boolean = positions(text, part).any()

    /** Whether [phrase], with the values that the code adds before or after it, spells out the whole [text]. */
    fun spells(
        text: String,
        phrase: Phrase
    ): Boolean =
        positions(text, phrase.text).any { index ->
            (index == 0 || phrase.before) && (index + phrase.text.length == text.length || phrase.after)
        }

    private fun positions(
        text: String,
        part: String
    ): Sequence<Int> =
        generateSequence(text.indexOf(part).takeIf { it >= 0 }) { index ->
            text.indexOf(part, index + 1).takeIf { it >= 0 }
        }.filter { index ->
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + part.length)
            !(before != null && before.isLetterOrDigit() && part.first().isLetterOrDigit()) &&
                !(after != null && after.isLetterOrDigit() && part.last().isLetterOrDigit())
        }

    /**
     * The number of whitespace-separated words in [text] that contain a letter of any script. In a script without
     * spaces between words, such as Chinese or Japanese, every two characters of a run count as a word.
     */
    fun words(text: String): Int =
        // External: https://arxiv.org/pdf/1309.1536 54% of the Chinese word tokens have one character and 42% have two,
        // so three words have about 4.5, and this count gives 3 from 5 on
        // ADR-023 the length of the words of Japanese
        word.findAll(text).sumOf { match -> if (unspaced.matches(match.value)) (match.value.length + 1) / 2 else 1 }
}

/**
 * Indexes the production phrases by their runs of letters and digits, so that a text is compared only with phrases
 * that may contain it or that it may contain. When a text contains a phrase at word boundaries, as [Phrases.contains]
 * finds it, every run of the phrase is also a run of the text. The rarest run of a phrase is therefore enough to find
 * it. A text that holds a value next to an open end of a phrase matches only with [minWords] words from the phrases.
 */
class PhraseIndex(
    phrases: Collection<Phrase>,
    private val minWords: Int = 1
) {
    private val all = phrases.toList()
    private val byRun = HashMap<String, MutableList<Int>>()
    private val byRarest = HashMap<String, MutableList<Int>>()

    init {
        val runs = all.map { runs(it.text).toSet() }
        runs.forEachIndexed { id, set -> set.forEach { byRun.getOrPut(it) { mutableListOf() } += id } }
        runs.forEachIndexed { id, set ->
            set.minByOrNull { byRun.getValue(it).size }?.let { byRarest.getOrPut(it) { mutableListOf() } += id }
        }
    }

    /**
     * Whether a phrase contains [text] or [text] contains a phrase, at word boundaries, or whether [text] holds a value
     * where a phrase is open, as [crosses] decides.
     */
    fun matches(text: String): Boolean {
        val runs = runs(text).toSet()
        return inside(runs).any { Phrases.contains(text, all[it].text) } || around(text, runs) || crosses(text)
    }

    /**
     * Whether [text] has a one-word value at an open end of a phrase that covers at least [minWords] words of [text],
     * as in `v1.2.0 has no valid signature`. Two phrases of one template count together, as in `already sent 10 files`.
     */
    fun crosses(text: String): Boolean {
        val words = Phrases.normalize(text).split(' ')
        return words.indices.any { value ->
            val left = words.take(value).joinToString(" ")
            val right = words.drop(value + 1).joinToString(" ")
            val ending = if (left.isEmpty()) emptyList() else ending(left)
            val starting = if (right.isEmpty()) emptyList() else starting(right)
            val joined = ending.any { phrase -> starting.any { it.text == phrase.next } }
            (starting.isNotEmpty() && Phrases.words(right) >= minWords) ||
                (ending.isNotEmpty() && Phrases.words(left) >= minWords) ||
                (joined && Phrases.words(left) + Phrases.words(right) >= minWords)
        }
    }

    private fun ending(text: String): List<Phrase> =
        candidates(text).filter { phrase ->
            val start = phrase.text.length - text.length
            phrase.after && phrase.text.endsWith(text) &&
                Phrases.contains(phrase.text.substring(maxOf(start - 1, 0)), text)
        }

    private fun starting(text: String): List<Phrase> =
        candidates(text).filter { phrase ->
            phrase.before && phrase.text.startsWith(text) &&
                Phrases.contains(phrase.text.take(text.length + 1), text)
        }

    private fun candidates(text: String): List<Phrase> =
        runs(text)
            .minByOrNull { byRun[it]?.size ?: 0 }
            ?.let { byRun[it] }
            .orEmpty()
            .map { all[it] }

    /**
     * Whether the production code spells out the whole [text]. A phrase contains it, or a phrase inside it spells it
     * out with the values that the code adds around the phrase, as `Set my times to ` + a time does.
     */
    fun spells(text: String): Boolean {
        val runs = runs(text).toSet()
        return around(text, runs) || inside(runs).any { Phrases.spells(text, all[it]) }
    }

    private fun inside(runs: Set<String>): List<Int> = runs.flatMap { byRarest[it].orEmpty() }

    private fun around(
        text: String,
        runs: Set<String>
    ): Boolean {
        val candidates = runs.minByOrNull { byRun[it]?.size ?: 0 }?.let { byRun[it] }.orEmpty()
        return candidates.any { Phrases.contains(all[it].text, text) }
    }

    private fun runs(text: String): List<String> {
        val found = mutableListOf<String>()
        var start = -1
        for (index in 0..text.length) {
            val inRun = index < text.length && text[index].isLetterOrDigit()
            if (inRun && start < 0) start = index
            if (!inRun && start >= 0) found += text.substring(start, index).also { start = -1 }
        }
        return found
    }
}
