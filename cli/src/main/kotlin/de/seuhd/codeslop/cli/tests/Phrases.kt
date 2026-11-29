package de.seuhd.codeslop.cli.tests

/** Splits string literals into phrases of words, so that the rules can compare the texts of tests and production. */
object Phrases {
    private const val UNSPACED = """\p{IsHan}\p{IsHiragana}\p{IsKatakana}"""
    private val placeholder = Regex("""\$\{[^}]*}|\$\w+|%[-+ #0-9.]*[a-zA-Z]|\{\d*}|\\[nrt]|\n""")
    private val word = Regex("""[$UNSPACED]+|[^\s$UNSPACED]*[\p{L}&&[^$UNSPACED]][^\s$UNSPACED]*""")
    private val unspaced = Regex("""[$UNSPACED]+""")

    /** The parts of [literal] between its placeholders, normalized, such as the static parts of a format string. */
    fun fragments(literal: String): List<String> =
        literal.split(placeholder).map(::normalize).filter { it.isNotEmpty() }

    /** [text] with its whitespace collapsed and trimmed. */
    fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** Whether [text] holds [part] with a word boundary at both ends, so that `in the` is no part of `in theory`. */
    fun contains(
        text: String,
        part: String
    ): Boolean {
        var index = text.indexOf(part)
        var found = false
        while (!found && index >= 0) {
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + part.length)
            found = !(before != null && before.isLetterOrDigit() && part.first().isLetterOrDigit()) &&
                !(after != null && after.isLetterOrDigit() && part.last().isLetterOrDigit())
            index = text.indexOf(part, index + 1)
        }
        return found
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
    phrases: Collection<String>
) {
    private val all = phrases.toList()
    private val byRun = HashMap<String, MutableList<Int>>()
    private val byRarest = HashMap<String, MutableList<Int>>()

    init {
        val runs = all.map { runs(it).toSet() }
        runs.forEachIndexed { id, set -> set.forEach { byRun.getOrPut(it) { mutableListOf() } += id } }
        runs.forEachIndexed { id, set ->
            set.minByOrNull { byRun.getValue(it).size }?.let { byRarest.getOrPut(it) { mutableListOf() } += id }
        }
    }

    /** Whether a phrase contains [text] or [text] contains a phrase, at word boundaries. */
    fun matches(text: String): Boolean {
        val runs = runs(text).toSet()
        val inside = runs.flatMap { byRarest[it].orEmpty() }
        val around = runs.minByOrNull { byRun[it]?.size ?: 0 }?.let { byRun[it] }.orEmpty()
        return inside.any { Phrases.contains(text, all[it]) } || around.any { Phrases.contains(all[it], text) }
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
