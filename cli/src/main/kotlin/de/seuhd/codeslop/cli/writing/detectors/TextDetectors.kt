package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Finds the characters and code point ranges of a rule outside code spans and quotations (rules
 * `no-typographic-characters` and `no-emoji-in-messages`). An emoji is what Unicode defines as one: a character in
 * [WritingRule.emoji], which shows as an emoji by default, or one in [WritingRule.emojiWithSelector] before the
 * variation selector U+FE0F. An emoji after an article, `of`, `each`, or `every`, as in `a ⚠️ entry`, names the symbol
 * and does not count.
 */
class CharactersDetector : WritingDetector {
    override val name = "characters"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        proseLines(passages).flatMap { (passage, number, line) ->
            val codes = line.codePoints().toArray()
            codes
                .withIndex()
                .asSequence()
                .filter { (index, code) ->
                    code in rule.characters || rule.ranges.any { code in it } ||
                        (emoji(rule, code, codes.getOrNull(index + 1)) && !named(codes, index))
                }.map { it.value }
                .distinct()
                .map { code ->
                    val name = Character.getName(code) ?: "U+%04X".format(code)
                    rule.finding(passage, number, "uses U+%04X %s".format(code, name))
                }.toList()
        }

    private fun emoji(
        rule: WritingRule,
        code: Int,
        next: Int?
    ): Boolean = code in rule.emoji || (next == EMOJI_SELECTOR && code in rule.emojiWithSelector)

    private fun named(
        codes: IntArray,
        index: Int
    ): Boolean {
        val before = String(codes, 0, index).trimEnd()
        return before.length < String(codes, 0, index).length && before.substringAfterLast(' ').lowercase() in NAMING
    }

    private companion object {
        const val EMOJI_SELECTOR = 0xFE0F
    }
}

private val NAMING = setOf("a", "an", "the", "of", "each", "every")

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
        val paragraphs = mutableListOf(mutableListOf<IndexedValue<String>>())
        for (line in passage.prose.withIndex()) {
            if (line.value.isBlank()) paragraphs += mutableListOf<IndexedValue<String>>() else paragraphs.last() += line
        }
        paragraphs.filter { it.isNotEmpty() }.map { lines ->
            Run(passage, passage.line + lines.first().index, lines.joinToString("\n") { it.value })
        }
    }

/**
 * Finds the words and phrases of a rule, matched as the avoided words of a repository are, also across the lines of a
 * paragraph. In [WritingContext.vocabularyKinds], a word that the repository also avoids is left to the check of the
 * repository. A word in [WritingRule.candidateWords] gives a candidate, and a longer phrase of the rule that contains
 * it gives its own finding. The detector skips a sentence with a BCP 14 keyword in capitals, such as SHOULD, because
 * the sentence is a requirement in the terms of a specification.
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
            words
                .findAt(run.text)
                .filter { (range, use) ->
                    use.word.lowercase() !in ownWords && !specification(run.text, range)
                }.map { (range, use) ->
                    rule.finding(
                        run.passage,
                        run.line(range.first),
                        "uses \"${use.word}\". Use instead: ${use.instead}",
                        candidate = use.word in rule.candidateWords
                    )
                }
        }
    }
}

private fun specification(
    text: String,
    range: IntRange
): Boolean {
    val before = text.substring(0, range.first).split(SENTENCE_END).last()
    val after = text.substring(range.first).split(SENTENCE_END).first()
    return BCP14.containsMatchIn(before + after)
}

private val SENTENCE_END = Regex("""[.!?](?=\s|$)""")
private val BCP14 = Regex("""\b(?:MUST|SHALL|SHOULD|MAY|REQUIRED|RECOMMENDED|OPTIONAL)\b""")

/**
 * Finds the words that the repository and its glossary avoid, also across the lines of a paragraph (rule
 * `no-avoided-words-in-messages`).
 */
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
 * Finds the sentences with more words than the maximum of a rule (rule `sentence-within-word-limit`). For a rule with
 * `min-words`, it finds the sentences from `min-words` up to the maximum (rule `one-point-per-long-sentence`).
 * `[writing] max-sentence-words` overrides the maximum of both rules.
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
 * Finds the patterns of a rule in its scope: each `line`, each `sentence`, the start of each sentence
 * (`sentence-start`), the first sentence of each paragraph (`paragraph-start`), each `heading`, or a whole `passage`.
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
