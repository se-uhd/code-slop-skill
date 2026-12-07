package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.writing.Prose

internal class Word(
    raw: String,
    index: Int,
    names: Set<String>
) {
    val text = raw.trim { !it.isLetterOrDigit() && it !in APOSTROPHES }
    val lower = text.lowercase().replace('’', '\'')
    val closes = text.isEmpty() || raw.last() in CLOSING
    val opens = raw.first() in OPENING
    val placeholder = text == Prose.PLACEHOLDER
    private val genitive = lower.endsWith("'s") || lower.endsWith("s'")
    val function = lower in FUNCTION_WORDS || genitive
    val name =
        !placeholder && !function && text.isNotEmpty() &&
            ((index > 0 && text.first().isUpperCase()) || text.drop(1).any(Char::isUpperCase) || text in names)
    val number = (lower.isNotEmpty() && lower.all(Char::isDigit)) || lower in NUMBERS
    val label = placeholder || name || number
    val pronoun = lower in PRONOUNS
    val identifier = !placeholder && IDENTIFIER.containsMatchIn(raw.trimEnd { it in CLOSING })
    val determiner = lower in DETERMINERS || genitive || number
    val plural = !placeholder && !name && !function && lower.endsWith("s") && SINGULAR_ENDINGS.none(lower::endsWith)
    val content = !closes && !function
    val adjectival = ADJECTIVAL.any { lower.length > it.length + 2 && lower.endsWith(it) }
    val opensObject = lower !in NOUN_FOLLOWERS && (function || adjectival || label || identifier)
    val startsObject = (determiner || pronoun || placeholder) && lower !in OPENS_CLAUSE

    private companion object {
        const val APOSTROPHES = "'’"
        private val OPENS_CLAUSE = setOf("that", "which")
        const val CLOSING = ",;:)]}.!?"
        const val OPENING = "([{"
        private val SINGULAR_ENDINGS = listOf("ss", "us", "is", "'s")
        private val ADJECTIVAL = listOf("ed", "est")
        private val IDENTIFIER = Regex("""[/_]|\w\.\w""")
    }
}

internal class Phrase(
    val start: Int,
    val head: Int,
    val determined: Boolean
)

private fun words(text: String): Set<String> = text.split(' ').toSet()

private val DETERMINERS =
    words(
        "the a an this that these those each every its their our your my his her any another some no all both either " +
            "neither whose which what several many few most such"
    )
private val NUMBERS = words("one two three four five six seven eight nine ten")
internal val SINGULAR_NUMBERS = setOf("one", "1")
internal val PREPOSITIONS =
    words(
        "of in on at for from with without by about under over into onto through between within inside outside " +
            "behind beyond during per like near across along among around against toward towards via to upon beside " +
            "below above after before since until than"
    )
internal val CONJUNCTIONS =
    words(
        "and or but nor so yet because if when while where whether although though unless as once whereas " +
            "whenever wherever"
    )
private val PRONOUNS =
    words(
        "it this that these those they them he him she her we us you i me who whom which what ones others " +
            "something nothing anything everything itself themselves"
    )
internal val MODALS =
    words(
        "can could will would may might must should shall do does did cannot can't won't wouldn't couldn't " +
            "shouldn't mustn't doesn't don't didn't"
    )
internal val AUXILIARIES =
    MODALS +
        words(
            "is are was were be been being am has have had having isn't aren't wasn't weren't hasn't haven't hadn't " +
                "get gets got let lets"
        )
internal val ADVERBS =
    words(
        "not never also then only now still always often usually already just even really simply actually again " +
            "first sometimes rarely seldom ever mostly generally typically normally merely further therefore thus " +
            "hence instead likewise rather longer too soon later alone out up off down away back here there"
    )
private val FUNCTION_WORDS =
    buildSet {
        listOf(DETERMINERS, NUMBERS, PREPOSITIONS, CONJUNCTIONS, PRONOUNS, AUXILIARIES, ADVERBS).forEach(::addAll)
    }
internal val NOUN_FOLLOWERS = AUXILIARIES + words("of and or")
internal val BE_FORMS = words("is are was were be been being am isn't aren't wasn't weren't")
internal val RELATIVES = setOf("that", "which", "who")
internal val COORDINATORS = setOf("and", "or")
internal val PREDETERMINERS = setOf("such", "all", "both", "half")
internal val PERSONAL_PRONOUNS = setOf("i", "you", "he", "she", "it", "we", "they")
internal val PARTITIVES =
    words(
        "kind kinds type types sort sorts part parts set sets number numbers pair pairs group groups piece pieces rest"
    )
internal val SINGULAR_DETERMINERS =
    setOf("a", "an", "each", "every", "another", "one", "this", "that", "either", "neither")
internal val ATTRIBUTIVE =
    words(
        "first last next only other same further own new old current previous extra static full empty raw final main " +
            "single whole entire common local global public private internal external live dynamic special specific " +
            "original additional optional ephemeral automatic visible hidden temporary permanent partial complete " +
            "recent older newer earlier initial"
    )
internal val NOT_ADVERBS = setOf("apply", "assembly", "family", "supply", "anomaly", "monopoly", "multiply", "reply")
