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
        passages.filter { it.role != Passage.Role.QUOTE }.flatMap { passage ->
            passage.prose.withIndex().flatMap { (index, line) ->
                line
                    .codePoints()
                    .toArray()
                    .filter { code -> code in rule.characters || rule.ranges.any { code in it } }
                    .distinct()
                    .map { code ->
                        val name = Character.getName(code) ?: "U+%04X".format(code)
                        rule.finding(passage, passage.line + index, "uses U+%04X %s".format(code, name))
                    }
            }
        }
}

/** The words and phrases of a rule, as the avoided words of a repository match them. */
class WordsDetector : WritingDetector {
    override val name = "words"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val words = AvoidedWords(rule.words)
        return passages.filter { it.role != Passage.Role.QUOTE }.flatMap { passage ->
            passage.prose.withIndex().flatMap { (index, line) ->
                val ownWords =
                    context.vocabulary
                        .find(line)
                        .map { it.word.lowercase() }
                        .toSet()
                words.find(line).filter { it.word.lowercase() !in ownWords }.map {
                    rule.finding(passage, passage.line + index, "uses \"${it.word}\". Use instead: ${it.instead}")
                }
            }
        }
    }
}

/** The words that the repository and its glossary avoid, in the files that the vocabulary checks (rule W4). */
class VocabularyDetector : WritingDetector {
    override val name = "vocabulary"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> =
        passages.filter { it.role != Passage.Role.QUOTE && context.vocabulary.checks(it.path) }.flatMap { passage ->
            passage.prose.withIndex().flatMap { (index, line) ->
                context.vocabulary.find(line).map {
                    rule.finding(
                        passage,
                        passage.line + index,
                        "uses \"${it.word}\", which the repository avoids. Use instead: ${it.instead}"
                    )
                }
            }
        }
}

/** The sentences with more words than the maximum of a rule (rule W3). */
class SentenceLengthDetector : WritingDetector {
    override val name = "sentence-length"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val max = context.maxSentenceWords ?: rule.maxWords ?: return emptyList()
        return passages.flatMap { passage ->
            passage.sentences.filter { it.words.size > max }.map {
                rule.finding(passage, it.line, "has a sentence of ${it.words.size} words, more than $max")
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
