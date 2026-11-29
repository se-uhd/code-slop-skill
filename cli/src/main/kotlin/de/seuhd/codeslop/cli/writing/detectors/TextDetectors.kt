package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/** The characters and the ranges of code points of a rule, outside code spans and quotations (rules W1 and W2). */
class CharactersDetector : WritingDetector {
    override val name = "characters"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        proseLines(passages).flatMap { (passage, number, line) ->
            line
                .codePoints()
                .toArray()
                .filter { code -> code in rule.characters || rule.ranges.any { code in it } }
                .distinct()
                .map { code ->
                    val name = Character.getName(code) ?: "U+%04X".format(code)
                    rule.finding(passage, number, "uses U+%04X %s".format(code, name))
                }
        }
}

private fun proseLines(passages: List<Passage>): List<Triple<Passage, Int, String>> =
    passages.filter { it.role != Passage.Role.QUOTE }.flatMap { passage ->
        passage.prose.withIndex().map { (index, line) -> Triple(passage, passage.line + index, line) }
    }

private class Run(
    val passage: Passage,
    private val first: Int,
    val text: String
) {
    fun line(offset: Int): Int = first + text.take(offset).count { it == '\n' }
}

private fun runs(passages: List<Passage>): List<Run> =
    passages.filter { it.role != Passage.Role.QUOTE }.flatMap { passage ->
        val runs = mutableListOf<Run>()
        var start = 0
        for (index in 0..passage.prose.size) {
            if (index == passage.prose.size || passage.prose[index].isBlank()) {
                if (index > start) {
                    runs += Run(passage, passage.line + start, passage.prose.subList(start, index).joinToString("\n"))
                }
                start = index + 1
            }
        }
        runs
    }

/**
 * The words and phrases of a rule, as the avoided words of a repository match them, also across the lines of a
 * paragraph. A word that the repository avoids gives way to its entry only in the kinds of
 * [WritingContext.vocabularyKinds], where a check of that entry fails.
 */
class WordsDetector : WritingDetector {
    override val name = "words"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val words = AvoidedWords(rule.words)
        return runs(passages).flatMap { run ->
            val ownWords =
                if (run.passage.kind in context.vocabularyKinds) {
                    context.vocabulary
                        .findAt(run.text)
                        .map { it.second.word.lowercase() }
                        .toSet()
                } else {
                    emptySet()
                }
            words.findAt(run.text).filter { it.second.word.lowercase() !in ownWords }.map { (range, use) ->
                rule.finding(run.passage, run.line(range.first), "uses \"${use.word}\". Use instead: ${use.instead}")
            }
        }
    }
}

/** The words that the repository and its glossary avoid, also across the lines of a paragraph (rule W4). */
class VocabularyDetector : WritingDetector {
    override val name = "vocabulary"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        runs(passages).flatMap { run ->
            context.vocabulary.findAt(run.text).map { (range, use) ->
                rule.finding(
                    run.passage,
                    run.line(range.first),
                    "uses \"${use.word}\", which the repository avoids. Use instead: ${use.instead}"
                )
            }
        }
}

/**
 * The sentences with more words than the maximum of a rule (rule W3), or, for a rule with `min-words`, the sentences
 * of `min-words` up to the maximum (rule W48). `[writing] max-sentence-words` sets the maximum of both.
 */
class SentenceLengthDetector : WritingDetector {
    override val name = "sentence-length"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val max = context.maxSentenceWords ?: rule.maxWords ?: return emptyList()
        val min = rule.minWords
        val (counts, limit) =
            if (min == null) {
                max + 1..Int.MAX_VALUE to "more than $max"
            } else {
                min..max to "from $min to $max"
            }
        return passages.flatMap { passage ->
            passage.sentences.filter { it.words.size in counts }.map {
                rule.finding(passage, it.line, "has a sentence of ${it.words.size} words, $limit")
            }
        }
    }
}

/**
 * The patterns of a rule in its scope: each `line`, each `sentence`, the start of each sentence (`sentence-start`), the
 * first sentence of each paragraph (`paragraph-start`), each `heading`, or the text of a whole `passage`.
 */
class PatternsDetector : WritingDetector {
    override val name = "patterns"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        passages.flatMap { passage ->
            texts(rule.scope, passage).mapNotNull { (line, text) ->
                rule.patterns.firstNotNullOfOrNull { it.find(text) }?.let { match ->
                    rule.finding(passage, line, "uses \"${match.value.trim()}\"")
                }
            }
        }

    private fun texts(
        scope: String,
        passage: Passage
    ): List<Pair<Int, String>> =
        when (scope) {
            "heading" -> {
                listOf(passage.line to passage.prose.joinToString(" ")).takeIf { passage.role == Passage.Role.HEADING }
            }

            "sentence", "sentence-start" -> {
                passage.sentences.map { it.line to it.text }
            }

            "paragraph-start" -> {
                passage.sentences.distinctBy { it.segment }.map { it.line to it.text }
            }

            "passage" -> {
                listOf(
                    passage.line to passage.sentences.joinToString(" ") { it.text }
                ).takeIf { passage.sentences.any() }
            }

            else -> {
                passage.prose.mapIndexed { index, line -> passage.line + index to line }.takeIf {
                    passage.role != Passage.Role.QUOTE
                }
            }
        }.orEmpty()
}
