package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.Sentence
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Finds headings below the title in title case (rule `sentence-case-headings`), ignoring text in parentheses. In such
 * a heading, every word after the first, apart from short words and an ID such as `FR-10` or `ADR 013:`, starts with a
 * capital. At least two of these words are neither acronyms nor proper nouns, which the Markdown files capitalize
 * within a sentence.
 */
class TitleCaseDetector : WritingDetector {
    override val name = "title-case"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val proper = context.properNouns + properNouns(passages)
        return passages.filter { it.role == Passage.Role.HEADING }.mapNotNull { heading ->
            val all =
                heading.prose
                    .joinToString(" ")
                    .replace(PARENTHESES, " ")
                    .split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
            val first = all.indexOfFirst { word -> word.none(Char::isDigit) && !word.endsWith(":") }
            val words =
                all
                    .drop(first + 1)
                    .filter { word -> word.any(Char::isLetter) }
                    .map(::bare)
                    .filter { it.isNotEmpty() && it.lowercase() !in MINOR }
            val capitals =
                words.filter {
                    it.first().isUpperCase() &&
                        it
                            .drop(
                                1
                            ).all(Char::isLowerCase) && it !in proper
                }
            val title = words.all { it.first().isUpperCase() || !it.first().isLetter() }
            rule.finding(heading, heading.line, "writes ${capitals.joinToString(", ")} with a capital").takeIf {
                title && capitals.size >= MIN_CAPITALS
            }
        }
    }

    companion object {
        private const val MIN_CAPITALS = 2
        private val PARENTHESES = Regex("""\([^)]*\)""")
        private val MINOR =
            setOf(
                "a",
                "an",
                "the",
                "and",
                "or",
                "nor",
                "but",
                "of",
                "in",
                "on",
                "at",
                "to",
                "for",
                "by",
                "with",
                "from",
                "as",
                "vs"
            )

        private fun bare(word: String): String = word.trim { !it.isLetterOrDigit() }

        /** The words that [passages] capitalize in the middle of a sentence, outside headings. */
        fun properNouns(passages: List<Passage>): Set<String> =
            passages
                .asSequence()
                .filter { !it.heading }
                .flatMap { it.sentences }
                .flatMap { sentence ->
                    sentence.text
                        .split(' ')
                        .drop(1)
                        .map(::bare)
                }.filter { it.firstOrNull()?.isUpperCase() == true }
                .toSet()
    }
}

/**
 * Finds runs of short sentences in one passage (rule `no-punchy-fragments`): at least `min-run` sentences in a row of
 * at most `max-words` words each.
 */
class FragmentsDetector : WritingDetector {
    override val name = "fragments"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val max = rule.maxWords ?: return emptyList()
        return passages.flatMap { passage ->
            runs(passage.sentences) { it.words.size in 1..max }.filter { it.size >= rule.minRun }.map { run ->
                rule.finding(passage, run.first().line, "has ${run.size} fragments in a row")
            }
        }
    }
}

/**
 * Finds runs of consecutive paragraphs or items with a first sentence that matches a pattern of the rule (rule
 * `no-disguised-enumeration`).
 */
class OpeningsDetector : WritingDetector {
    override val name = "openings"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        runs(passages) { passage ->
            val first =
                passage.sentences
                    .firstOrNull()
                    ?.text
                    .orEmpty()
            (passage.role == Passage.Role.TEXT || passage.role == Passage.Role.ITEM) &&
                rule.patterns.any { it.containsMatchIn(first) }
        }.filter { it.size >= rule.minRun }.map { run ->
            rule.finding(run[1], run[1].line, "opens ${run.size} paragraphs or items in a row with an ordinal")
        }
}

/**
 * Finds consecutive sentences of a passage, or consecutive items of a list, that open with the same two words (rule
 * `no-repeated-openings`). An item that opens with a label and a colon, such as `Result for pi: Tags exist.`, belongs
 * to a list of labels, which repeats its openings on purpose, so the item ends a run of items.
 */
class AnaphoraDetector : WritingDetector {
    override val name = "anaphora"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val inPassages =
            passages.flatMap { passage ->
                sameOpening(passage.sentences, rule.minRun).map { (run, opening) ->
                    rule.finding(passage, run.first().line, "opens ${run.size} sentences in a row with \"$opening\"")
                }
            }
        val inLists =
            lists(passages)
                .flatMap { list ->
                    runs(list) { item ->
                        item.sentences
                            .firstOrNull()
                            ?.text
                            ?.let(LABEL::containsMatchIn) != true
                    }
                }.flatMap { items ->
                    val firsts = items.mapNotNull { item -> item.sentences.firstOrNull()?.let { item to it } }
                    sameOpening(firsts.map { it.second }, rule.minRun).map { (run, opening) ->
                        val item = firsts.first { it.second == run.first() }.first
                        rule.finding(item, item.line, "opens ${run.size} items in a row with \"$opening\"")
                    }
                }
        return inPassages + inLists
    }

    private fun sameOpening(
        sentences: List<Sentence>,
        minRun: Int
    ): List<Pair<List<Sentence>, String>> {
        fun opening(sentence: Sentence): String? =
            sentence.words
                .take(2)
                .takeIf { it.size == 2 }
                ?.joinToString(" ") { it.lowercase() }
        val runs = mutableListOf<Pair<List<Sentence>, String>>()
        var start = 0
        while (start < sentences.size) {
            val opening = opening(sentences[start])
            var end = start + 1
            while (opening != null && end < sentences.size && opening(sentences[end]) == opening) end++
            if (opening != null && end - start >= minRun) runs += sentences.subList(start, end) to opening
            start = end
        }
        return runs
    }

    private companion object {
        private val LABEL = Regex("""^[^:]*\S:(?:\s|$)""")
    }
}

/** Finds lists in which most items start with bold text (rule `no-bold-item-openings`). */
class BoldItemsDetector : WritingDetector {
    override val name = "bold-items"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        lists(passages).filter { it.size >= rule.minRun }.mapNotNull { items ->
            val bold =
                items.count {
                    it.lines
                        .first()
                        .trimStart()
                        .startsWith("**")
                }
            rule
                .finding(items.first(), items.first().line, "bolds the first words of $bold of ${items.size} items")
                .takeIf { bold * 2 > items.size }
        }
}

internal fun lists(passages: List<Passage>): List<List<Passage>> =
    runs(passages) { it.role == Passage.Role.ITEM }.map { run -> run.filter { it.lines.isNotEmpty() } }

internal fun <T> runs(
    items: List<T>,
    test: (T) -> Boolean
): List<List<T>> {
    val runs = mutableListOf<List<T>>()
    var run = mutableListOf<T>()
    for (item in items) {
        if (test(item)) {
            run += item
        } else {
            if (run.isNotEmpty()) runs += run
            run = mutableListOf()
        }
    }
    if (run.isNotEmpty()) runs += run
    return runs
}
