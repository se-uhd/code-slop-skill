package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Finds the abbreviations in capitals that a text uses without a definition (rule `define-abbreviations`), each once
 * at its first line. The text is all passages of one file or one session text. A definition puts the abbreviation in
 * parentheses after its words, as in `Simplified Technical English (STE)`, or before words with initials that spell
 * it. A glossary name, an abbreviation inside one, and a common abbreviation of the rule do not need a definition. A
 * word that the text also writes in lowercase, a word of more than five letters, and a word in the `capitals` list of
 * the rule are not abbreviations.
 */
class AbbreviationsDetector : WritingDetector {
    override val name = "abbreviations"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val text = passages.flatMap { it.prose }.joinToString("\n")
        val known =
            buildSet {
                addAll(rule.abbreviations)
                addAll(rule.capitals)
                addAll(glossary(context.glossary))
                addAll(defined(text))
            }
        val lowercase = LOWERCASE.findAll(text).map { it.value }.toSet()
        val uses =
            passages
                .filter { it.role != Passage.Role.QUOTE }
                .flatMap { passage ->
                    passage.prose.withIndex().flatMap { (index, line) ->
                        ABBREVIATION.findAll(line).map { Triple(it.groupValues[1], passage, passage.line + index) }
                    }
                }.filter { (abbreviation) ->
                    abbreviation !in known && abbreviation.lowercase() !in lowercase &&
                        abbreviation.count(Char::isLetter) <= MAX_LETTERS
                }
        return uses.distinctBy { it.first }.map { (abbreviation, passage, line) ->
            rule.finding(passage, line, "uses the abbreviation $abbreviation, which the text does not define")
        }
    }

    private fun glossary(names: Set<String>): Set<String> =
        names + names.flatMap { name -> ABBREVIATION.findAll(name).map { it.groupValues[1] } }

    private fun defined(text: String): Set<String> =
        INSIDE.findAll(text).map { it.groupValues[1] }.toSet() +
            BEFORE
                .findAll(text)
                .filter { initials(it.groupValues[2]) == letters(it.groupValues[1]) }
                .map { it.groupValues[1] }

    private fun initials(words: String): String =
        words
            .split(SEPARATOR)
            .flatMap { it.split(CAMEL) }
            .map { word -> word.filter(Char::isLetter) }
            .filter { it.isNotEmpty() && it.lowercase() !in SMALL }
            .joinToString("") { it.first().uppercase() }

    private fun letters(abbreviation: String): String = abbreviation.filter(Char::isLetter)

    private companion object {
        private const val MAX_LETTERS = 5
        private const val TOKEN = """[A-Z][A-Z0-9]*[A-Z][A-Z0-9]*\+?"""
        private val ABBREVIATION = Regex("""(?<![\w./@$#-])($TOKEN)s?(?![\w+]|-[A-Z\d]|\.[a-z])""")
        private val INSIDE = Regex("""\(($TOKEN)s?[),;]""")
        private val BEFORE = Regex("""(?<![\w-])($TOKEN)s? \(([^()]+)\)""")
        private val LOWERCASE = Regex("""\b[a-z]+\b""")
        private val SEPARATOR = Regex("""[\s-]+""")
        private val CAMEL = Regex("""(?<=[a-z])(?=[A-Z])""")
        private val SMALL = setOf("a", "an", "and", "by", "for", "in", "of", "on", "or", "the", "to", "with")
    }
}
