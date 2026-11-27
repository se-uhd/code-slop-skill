package de.seuhd.codeslop.models.statechart

/**
 * A TLC configuration file, split into its INVARIANTs and the other tokens.
 *
 * @property invariants the names after INVARIANT or INVARIANTS
 * @property rest the other tokens of the file, in their order
 */
class TlcConfig(
    val invariants: List<String>,
    private val rest: List<String>
) {
    /** Whether a state without a step out breaks a rule, which `CHECK_DEADLOCK FALSE` turns off. */
    val checksDeadlock: Boolean =
        rest.indexOf("CHECK_DEADLOCK").let { index -> index < 0 || rest.getOrNull(index + 1) != "FALSE" }

    /**
     * Returns the text of the configuration with only the INVARIANTs [keep].
     *
     * @param keep the INVARIANTs for TLC to check
     */
    fun withInvariants(keep: List<String>): String =
        buildString {
            appendLine(rest.joinToString(" "))
            if (keep.isNotEmpty()) appendLine("INVARIANTS ${keep.joinToString(" ")}")
        }

    companion object {
        private val KEYWORDS =
            setOf(
                "CONSTANT",
                "CONSTANTS",
                "INIT",
                "NEXT",
                "SPECIFICATION",
                "INVARIANT",
                "INVARIANTS",
                "PROPERTY",
                "PROPERTIES",
                "CONSTRAINT",
                "CONSTRAINTS",
                "ACTION_CONSTRAINT",
                "ACTION_CONSTRAINTS",
                "SYMMETRY",
                "VIEW",
                "CHECK_DEADLOCK",
                "POSTCONDITION",
                "ALIAS"
            )

        private val UNSUPPORTED =
            setOf("CONSTRAINT", "CONSTRAINTS", "ACTION_CONSTRAINT", "ACTION_CONSTRAINTS", "PROPERTY", "PROPERTIES")

        /**
         * Parses a TLC configuration file without its comments. The command does not support a CONSTRAINT, with which
         * TLC leaves out the steps from the states at the bound, so that these states would count as deadlocks. It does
         * not support a PROPERTY either, which needs the check of a temporal formula.
         *
         * @param text the content of the file
         * @return the INVARIANTs and the other tokens of the file
         * @throws IllegalArgumentException if the file uses a keyword that the command does not support
         */
        fun parse(text: String): TlcConfig {
            val tokens = withoutComments(text).split(Regex("\\s+")).filter { it.isNotEmpty() }
            val unsupported = tokens.filter { it in UNSUPPORTED }.distinct()
            require(
                unsupported.isEmpty()
            ) { "The command does not support ${unsupported.joinToString()} in a TLC configuration." }
            val invariants = mutableListOf<String>()
            val rest = mutableListOf<String>()
            var inInvariants = false
            for (token in tokens) {
                if (token in KEYWORDS) inInvariants = token.startsWith("INVARIANT")
                when {
                    token.startsWith("INVARIANT") && token in KEYWORDS -> Unit
                    inInvariants -> invariants += token
                    else -> rest += token
                }
            }
            return TlcConfig(invariants, rest)
        }
    }
}

/**
 * Returns [text] without the comments of TLA+, which TLC also reads in a configuration. A line comment runs from `\*`
 * to the end of the line, and a block comment from `(*` to `*)`, which may contain other block comments. A comment mark
 * inside a string stays.
 */
internal fun withoutComments(text: String): String {
    val out = StringBuilder()
    var depth = 0
    var i = 0
    while (i < text.length) {
        i =
            when {
                text.startsWith("(*", i) -> {
                    depth++
                    i + 2
                }

                depth > 0 && text.startsWith("*)", i) -> {
                    depth--
                    i + 2
                }

                depth > 0 -> {
                    i + 1
                }

                text.startsWith("\\*", i) -> {
                    text.indexOf('\n', i).takeIf { it >= 0 } ?: text.length
                }

                text[i] == '"' -> {
                    copyString(text, i, out)
                }

                else -> {
                    out.append(text[i])
                    i + 1
                }
            }
    }
    return out.toString()
}

private fun copyString(
    text: String,
    start: Int,
    out: StringBuilder
): Int {
    var i = start + 1
    while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
    val end = minOf(i + 1, text.length)
    out.append(text, start, end)
    return end
}
