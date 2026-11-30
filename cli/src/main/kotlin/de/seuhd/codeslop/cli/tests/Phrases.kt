package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.SourceFile

/** A phrase of the production code, and whether the code adds a value [before] or [after] it, as a template does. */
data class Phrase(
    val text: String,
    val before: Boolean = false,
    val after: Boolean = false
)

/** Splits string literals into phrases of words, so that the rules can compare the texts of tests and production. */
object Phrases {
    private const val UNSPACED = """\p{IsHan}\p{IsHiragana}\p{IsKatakana}"""
    private val placeholder = Regex("""\$\{[^}]*}|\$\w+|%[-+ #0-9.]*[a-zA-Z]|\{\d*}|\\[nrt]|\n""")
    private val word = Regex("""[$UNSPACED]+|[^\s$UNSPACED]*[\p{L}&&[^$UNSPACED]][^\s$UNSPACED]*""")
    private val unspaced = Regex("""[$UNSPACED]+""")

    /**
     * The phrases of the string literals of the production file [file], without its documentation. A phrase is open on
     * a side where a placeholder, an interpolation, or a `+` adds a value, so that the code spells out a longer text.
     */
    fun of(file: SourceFile): List<Phrase> {
        val tokens = file.tokens
        val parts = file.parts.associateBy { it.content }
        return (file.strings - file.documentation).flatMap { span ->
            val part = parts[span]
            val literal = tokens.literals.of(maxOf(tokens.indexAt(span.start + 1) - 1, 0))
            val before =
                part?.let { it.content.start > it.template.start } == true || tokens.isSymbol(literal.first - 1, "+")
            val after = part?.let { it.content.end < it.template.end } == true || tokens.isSymbol(literal.last + 1, "+")
            val pieces = file.text.substring(span.range).split(placeholder)
            pieces.mapIndexedNotNull { index, piece ->
                normalize(piece).takeIf { it.isNotEmpty() }?.let {
                    Phrase(it, before = before || index > 0, after = after || index < pieces.lastIndex)
                }
            }
        }
    }

    /** [text] with its whitespace collapsed and trimmed. */
    fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** Whether [text] holds [part] with a word boundary at both ends, so that `in the` is no part of `in theory`. */
    fun contains(
        text: String,
        part: String
    ): Boolean = positions(text, part).any()

    /** Whether [phrase], with the values that its code adds before or after it, spells out the whole [text]. */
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
     * The number of the words of [text] that contain a letter of any script, where whitespace separates the words. In a
     * script without spaces between words, such as Chinese or Japanese, every two characters of a run count as a word.
     */
    fun words(text: String): Int =
        word.findAll(text).sumOf { match -> if (unspaced.matches(match.value)) (match.value.length + 1) / 2 else 1 }
}

/**
 * The phrases of the production code by their runs of letters and digits, so that a text is compared only with the
 * phrases that may contain it or that it may contain. Each run of a phrase inside a text, at word boundaries as
 * [Phrases.contains] finds it, is a run of the text, so a phrase is a candidate for a text through its rarest run.
 */
class PhraseIndex(
    phrases: Collection<Phrase>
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

    /** Whether a phrase contains [text] or [text] contains a phrase, at word boundaries. */
    fun matches(text: String): Boolean {
        val runs = runs(text).toSet()
        return inside(runs).any { Phrases.contains(text, all[it].text) } || around(text, runs)
    }

    /**
     * Whether the production code spells out the whole [text]. A phrase contains it, or a phrase inside it spells it
     * out with the values that its code adds before or after it, as `Set my times to ` + a time does.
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
