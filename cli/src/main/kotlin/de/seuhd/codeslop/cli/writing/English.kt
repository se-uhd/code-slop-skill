package de.seuhd.codeslop.cli.writing

/**
 * Whether a text is in English, the language of the writing rules. A text is in another language when most of its
 * letters belong to another script than Latin. It is also in another language when it holds at least [MIN_WORDS]
 * words of another language and more of them than function words of English. Such a word is a function word of
 * German, French, Spanish, Italian, Portuguese, or Dutch, an elision of French as in `s'appelle`, or a word with a
 * letter such as `ß` or `é`. Code spans and quotations are no words of the text.
 */
object English {
    /** Whether the cleaned [lines] are in English, or null when they hold too few function words to tell. */
    fun reads(lines: List<String>): Boolean? {
        val text = lines.joinToString(" ")
        val letters = text.codePoints().filter(Character::isLetter).toArray()
        val latin = letters.filter { Character.UnicodeScript.of(it) == Character.UnicodeScript.LATIN }.size
        val words = WORD.findAll(text.lowercase()).map { it.value }.toList()
        val english = words.filter { it in ENGLISH }.size
        val marked =
            words.filter { word -> word.any { it in MARKED } }.size + ELISION.findAll(text.lowercase()).toList().size
        val other = marked + OTHERS.maxOf { language -> words.filter { it in language }.size }
        return when {
            latin * 2 < letters.size || (other >= MIN_WORDS && other > english) -> false
            english >= MIN_WORDS -> true
            else -> null
        }
    }

    private const val MIN_WORDS = 2
    private val WORD = Regex("""\p{L}+""")
    private val ELISION = Regex("""(?<![\p{L}'])(?:[cdjlmnst]|qu)'(?=\p{L})""")
    private const val MARKED = "àâäãåæçèéêëìíîïñòóôõöøœùúûüÿß"

    private fun words(text: String): Set<String> = text.split(' ').toSet()

    private val ENGLISH =
        words(
            "the a an of to in and is are was were be been for on that this these those with it its as by at from " +
                "or not but which can will has have had if when than then there their they we you he she into only " +
                "also all any each no so do does did would should could may must what who how why where our your his " +
                "her them us"
        )

    private val OTHERS =
        listOf(
            words(
                "der die das den dem des und ist sind nicht ein eine einen einem einer eines mit auf für sich " +
                    "dass wenn aber oder wie noch auch werden wird wurde haben nach ich wir sie zu von bei aus im " +
                    "vom zum zur über unter durch nur schon dann kann können muss sehr hier ja doch mal es wo weil " +
                    "kein keine diese dieser dieses ihre sein seine uns ihm ihn"
            ),
            words(
                "le la les des un une et est sont pas que qui pour dans sur avec du au aux ce cette ces il elle nous " +
                    "vous ils elles mais ou ne se sa son ses leur leurs été être avoir fait très comme plus sans où " +
                    "même par tout de"
            ),
            words(
                "el los las una unos unas y es son está están que por para con del al pero como más este esta estos " +
                    "estas su sus se lo le les muy también porque cuando donde ya hay ser fue sin sobre entre hasta de"
            ),
            words(
                "il lo gli della delle dei degli una uno è sono non che per con del nel nella alla anche come più " +
                    "questo questa ma se si ci perché quando molto di"
            ),
            words(
                "os um uma uns umas é são não que para com do da dos das na nos nas mas como mais este esta isso " +
                    "também porque quando onde muito já ser foi sem de"
            ),
            words(
                "de het een en zijn niet van dat op te met voor aan er maar ook als bij nog wel dan naar uit worden " +
                    "wordt werd deze dit heeft hebben kan moet zal geen hoe waar"
            )
        )
}
