package de.seuhd.codeslop.cli.check

/**
 * The reason of a decision that removes findings, such as a suppression comment, an exclusion, a turned-off rule, or a
 * declined tool. Every check counts it the same way: it must hold a letter (ADR 023).
 */
object Reasons {
    private val LETTER = Regex("""\p{L}""")

    /** Whether [reason] gives a reason, which is a text that holds a letter. */
    fun given(reason: String?): Boolean = reason != null && LETTER.containsMatchIn(reason)
}
