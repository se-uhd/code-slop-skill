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

    /** The number of the words of [text] that contain a letter, where a word is separated by whitespace. */
    fun words(text: String): Int = word.findAll(text).count()
}
