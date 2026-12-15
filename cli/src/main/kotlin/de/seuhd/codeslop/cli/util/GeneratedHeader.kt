package de.seuhd.codeslop.cli.util

/**
 * Whether [text] has the header of a generated file: a comment line `Code generated ... DO NOT EDIT.` before the first
 * line of code, as Go marks a generated file, or `@generated` in a comment within the first 10 lines. A fix of such a
 * file belongs in its generator.
 */
fun hasGeneratedHeader(text: String): Boolean {
    val head = text.lineSequence().take(HEAD_LINES).toList()
    val header = head.takeWhile { it.isBlank() || COMMENT.containsMatchIn(it) }
    return header.any { GO_GENERATED.containsMatchIn(it) } ||
        head.any { COMMENT.containsMatchIn(it) && GENERATED.containsMatchIn(it) }
}

private const val HEAD_LINES = 10
private val COMMENT = Regex("""^\s*(?://|#|/\*|\*)""")
private val GO_GENERATED = Regex("""^\s*(?://|#)\s*Code generated .* DO NOT EDIT\.\s*$""")
private val GENERATED = Regex("""(?<![\w@])@generated\b""")
