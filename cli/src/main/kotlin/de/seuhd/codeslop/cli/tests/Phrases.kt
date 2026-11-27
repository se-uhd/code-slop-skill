package de.seuhd.codeslop.cli.tests

/** Splits string literals into phrases of words, so that the rules can compare the texts of tests and production. */
object Phrases {
    private val placeholder = Regex("""\$\{[^}]*}|\$\w+|%[-+ #0-9.]*[a-zA-Z]|\{\d*}|\\[nrt]|\n""")
    private val word = Regex("""\S*[A-Za-z]\S*""")

    /** The parts of [literal] between its placeholders, normalized, such as the static parts of a format string. */
    fun fragments(literal: String): List<String> =
        literal.split(placeholder).map(::normalize).filter { it.isNotEmpty() }

    /** [text] with its whitespace collapsed and trimmed. */
    fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** The number of the words of [text] that contain a letter, where a word is separated by whitespace. */
    fun words(text: String): Int = word.findAll(text).count()
}
