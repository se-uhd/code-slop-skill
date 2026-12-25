package de.seuhd.codeslop.cli.support

/**
 * The words of this message without the punctuation at their ends, so that a test compares each value that the code
 * fills in, such as `0.8` or `ci/baseline.csv`, as a whole and does not depend on the wording around it.
 */
fun String.words(): List<String> =
    split(Regex("\\s+")).map { it.trimEnd('.', ',', ':', ';') }.filter { it.isNotEmpty() }

/**
 * Those of [values] that [text] holds as a whole, in the order of the text and with repetitions. A value can have more
 * than one word, and `2` is not a value of `0.2` or `2.5`.
 */
fun valuesIn(
    text: String,
    values: Collection<String>
): List<String> {
    val longestFirst = values.sortedByDescending { it.length }
    val pattern = longestFirst.joinToString("|") { """(?<![\w./-])${Regex.escape(it)}(?![\w-]|[./]\w)""" }
    return Regex(pattern).findAll(text).map { it.value }.toList()
}

/** Those of [values] that [text] holds, as for a collection of values. */
fun valuesIn(
    text: String,
    vararg values: String
): List<String> = valuesIn(text, values.asList())
